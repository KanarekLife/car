package store

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"regexp"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/KanarekLife/car/internal/car"
)

// Where a change came from.
const (
	SourceWeb     = "web"
	SourceAndroid = "android"
	SourceAgent   = "agent"
	SourceImport  = "import"
)

// Mutation changes one record. Patch has the fields to set; null removes a field.
type Mutation struct {
	ID       string                     `json:"id"`
	CarID    string                     `json:"car_id"`
	RecordID string                     `json:"record_id"`
	Kind     string                     `json:"kind"`
	Patch    map[string]json.RawMessage `json:"patch,omitempty"`
	Delete   bool                       `json:"delete,omitempty"`
}

// Record is a stored record.
type Record struct {
	car.Record
	Seq       int64     `json:"seq"`
	Deleted   bool      `json:"deleted,omitempty"`
	UpdatedAt time.Time `json:"updated_at"`
}

// InvalidError is a mutation the data's rules refuse.
type InvalidError struct{ Err error }

func (e InvalidError) Error() string { return e.Err.Error() }

func invalid(format string, a ...any) error { return InvalidError{fmt.Errorf(format, a...)} }

var idRE = regexp.MustCompile(`^[A-Za-z0-9_-]{1,64}$`)

// ValidID reports whether a client may use this as an id.
func ValidID(id string) bool { return idRE.MatchString(id) }

// Apply applies one mutation.
func (s *Store) Apply(ctx context.Context, user, source string, m Mutation) (r Record, err error) {
	err = pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		r, err = apply(ctx, tx, user, source, m)
		return err
	})
	return r, err
}

// ApplyAll applies all mutations or none.
func (s *Store) ApplyAll(ctx context.Context, user, source string, list []Mutation) error {
	return pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		for _, m := range list {
			if _, err := apply(ctx, tx, user, source, m); err != nil {
				return fmt.Errorf("%s %s: %w", m.Kind, m.RecordID, err)
			}
		}
		return nil
	})
}

// lockCar takes the car's row lock, which orders all changes of a car, and checks the role.
func lockCar(ctx context.Context, tx pgx.Tx, user, id string, write bool) (role string, err error) {
	err = tx.QueryRow(ctx, `SELECT m.role FROM cars c JOIN members m ON m.car_id = c.id AND m.user_id = $2
		WHERE c.id = $1 AND c.deleted_at IS NULL FOR UPDATE OF c`, id, user).Scan(&role)
	if err != nil {
		return "", one(err)
	}
	if write && role == "viewer" {
		return role, ErrForbidden
	}
	return role, nil
}

func apply(ctx context.Context, tx pgx.Tx, user, source string, m Mutation) (Record, error) {
	if !ValidID(m.ID) || !ValidID(m.CarID) || !ValidID(m.RecordID) {
		return Record{}, invalid("ids must be 1 to 64 letters, digits, - or _")
	}
	if (m.Kind == car.KindCar) != (m.RecordID == m.CarID) {
		return Record{}, invalid("only the car's own record has the car's id")
	}
	role, err := lockCar(ctx, tx, user, m.CarID, true)
	if errors.Is(err, ErrNotFound) && m.Kind == car.KindCar && !m.Delete {
		// A new car. An id that exists already belongs to someone else, or was deleted.
		tag, err := tx.Exec(ctx, `INSERT INTO cars (id) VALUES ($1) ON CONFLICT DO NOTHING`, m.CarID)
		if err != nil {
			return Record{}, err
		}
		if tag.RowsAffected() == 0 {
			return Record{}, ErrNotFound
		}
		if _, err := tx.Exec(ctx, `INSERT INTO members (car_id, user_id, role) VALUES ($1, $2, 'owner')`, m.CarID, user); err != nil {
			return Record{}, err
		}
	} else if err != nil {
		return Record{}, err
	}
	if m.Kind == car.KindCar && m.Delete && role != "owner" {
		return Record{}, ErrForbidden
	}
	cur, err := getRecord(ctx, tx, m.CarID, m.RecordID)
	exists := err == nil
	if err != nil && !errors.Is(err, ErrNotFound) {
		return Record{}, err
	}
	var seen bool
	if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT FROM changes WHERE car_id = $1 AND mutation_id = $2)`, m.CarID, m.ID).Scan(&seen); err != nil {
		return Record{}, err
	}
	if seen {
		return cur, nil
	}
	if exists && cur.Kind != m.Kind {
		return Record{}, invalid("this record is a %s, not a %s", cur.Kind, m.Kind)
	}
	return write(ctx, tx, user, source, cur, exists, m)
}

// write merges the patch into the record, checks the result, and logs what changed.
func write(ctx context.Context, tx pgx.Tx, user, source string, cur Record, exists bool, m Mutation) (Record, error) {
	if m.Delete {
		if !exists || cur.Deleted {
			return cur, nil
		}
		if m.Kind == car.KindCar {
			if _, err := tx.Exec(ctx, `UPDATE cars SET deleted_at = now() WHERE id = $1`, m.CarID); err != nil {
				return cur, err
			}
		}
		cur.Deleted = true
		return save(ctx, tx, user, source, cur, "delete", nil, nil, m.ID)
	}
	data := map[string]json.RawMessage{}
	if exists {
		if err := json.Unmarshal(cur.Data, &data); err != nil {
			return cur, err
		}
	}
	before, after := map[string]json.RawMessage{}, map[string]json.RawMessage{}
	for k, v := range m.Patch {
		v, err := canonical(v)
		if err != nil {
			return cur, invalid("%s: %v", k, err)
		}
		old, err := canonical(data[k])
		if err != nil {
			return cur, err
		}
		if bytes.Equal(old, v) {
			continue
		}
		before[k], after[k] = old, v
		if string(v) == "null" {
			delete(data, k)
		} else {
			data[k] = v
		}
	}
	if exists && !cur.Deleted && len(after) == 0 {
		return cur, nil
	}
	raw, err := json.Marshal(data)
	if err != nil {
		return cur, err
	}
	if err := car.Validate(m.Kind, raw); err != nil {
		return cur, InvalidError{err}
	}
	if _, ok := after["attachments"]; ok {
		ids := car.AttachmentIDs(raw)
		var n int
		if err := tx.QueryRow(ctx, `SELECT count(*) FROM files WHERE car_id = $1 AND id = ANY($2)`, m.CarID, ids).Scan(&n); err != nil {
			return cur, err
		}
		if n != len(ids) {
			return cur, invalid("attachments: a file was not uploaded")
		}
	}
	op := "update"
	if !exists || cur.Deleted {
		op = "create"
	}
	return save(ctx, tx, user, source, Record{Record: car.Record{ID: m.RecordID, CarID: m.CarID, Kind: m.Kind, Data: raw}}, op, before, after, m.ID)
}

func save(ctx context.Context, tx pgx.Tx, user, source string, r Record, op string, before, after map[string]json.RawMessage, mutation string) (Record, error) {
	if before == nil {
		before, after = map[string]json.RawMessage{}, map[string]json.RawMessage{}
	}
	if err := tx.QueryRow(ctx, `UPDATE cars SET counter = counter + 1 WHERE id = $1 RETURNING counter`, r.CarID).Scan(&r.Seq); err != nil {
		return r, err
	}
	if err := tx.QueryRow(ctx, `INSERT INTO records (car_id, id, kind, data, seq, deleted) VALUES ($1, $2, $3, $4, $5, $6)
		ON CONFLICT (car_id, id) DO UPDATE SET data = $4, seq = $5, deleted = $6, updated_at = now() RETURNING updated_at`,
		r.CarID, r.ID, r.Kind, r.Data, r.Seq, r.Deleted).Scan(&r.UpdatedAt); err != nil {
		return r, err
	}
	_, err := tx.Exec(ctx, `INSERT INTO changes (car_id, record_id, kind, op, before, after, user_id, source, mutation_id)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)`, r.CarID, r.ID, r.Kind, op, before, after, user, source, mutation)
	return r, err
}

// canonical is a value written one way only, so that equal values are equal bytes.
func canonical(v json.RawMessage) (json.RawMessage, error) {
	if len(v) == 0 {
		return json.RawMessage("null"), nil
	}
	d := json.NewDecoder(bytes.NewReader(v))
	d.UseNumber()
	var x any
	if err := d.Decode(&x); err != nil {
		return nil, err
	}
	return json.Marshal(x)
}

const recordColumns = `id, car_id, kind, data, seq, deleted, updated_at`

func scanRecord(row pgx.CollectableRow) (r Record, err error) {
	err = row.Scan(&r.ID, &r.CarID, &r.Kind, &r.Data, &r.Seq, &r.Deleted, &r.UpdatedAt)
	return r, err
}

func getRecord(ctx context.Context, tx pgx.Tx, carID, id string) (Record, error) {
	rows, _ := tx.Query(ctx, `SELECT `+recordColumns+` FROM records WHERE car_id = $1 AND id = $2`, carID, id)
	r, err := pgx.CollectExactlyOneRow(rows, scanRecord)
	return r, one(err)
}

// ---------- reading ----------

// CarInfo is a car a user has access to.
type CarInfo struct {
	ID      string `json:"id"`
	Role    string `json:"role"`
	Counter int64  `json:"counter"`
}

// Cars lists the cars of a user.
func (s *Store) Cars(ctx context.Context, user string) ([]CarInfo, error) {
	rows, _ := s.db.Query(ctx, `SELECT c.id, m.role, c.counter FROM cars c JOIN members m ON m.car_id = c.id
		WHERE m.user_id = $1 AND c.deleted_at IS NULL ORDER BY c.created_at, c.id`, user)
	return pgx.CollectRows(rows, pgx.RowToStructByPos[CarInfo])
}

// Role is what a user may do with a car.
func (s *Store) Role(ctx context.Context, user, carID string) (role string, err error) {
	err = s.db.QueryRow(ctx, `SELECT m.role FROM cars c JOIN members m ON m.car_id = c.id
		WHERE c.id = $1 AND m.user_id = $2 AND c.deleted_at IS NULL`, carID, user).Scan(&role)
	return role, one(err)
}

// RecordsSince are the records changed after a counter, deleted ones included.
func (s *Store) RecordsSince(ctx context.Context, carID string, counter int64) ([]Record, error) {
	rows, _ := s.db.Query(ctx, `SELECT `+recordColumns+` FROM records WHERE car_id = $1 AND seq > $2 ORDER BY seq`, carID, counter)
	return pgx.CollectRows(rows, scanRecord)
}

// Load reads a car the user has access to.
func (s *Store) Load(ctx context.Context, user, carID string) (*car.Data, []Record, error) {
	if _, err := s.Role(ctx, user, carID); err != nil {
		return nil, nil, err
	}
	all, err := s.RecordsSince(ctx, carID, 0)
	if err != nil {
		return nil, nil, err
	}
	live := []Record{}
	var records []car.Record
	for _, r := range all {
		if !r.Deleted {
			live = append(live, r)
			records = append(records, r.Record)
		}
	}
	d, err := car.Load(records)
	return d, live, err
}

// ---------- change log ----------

// Change is an entry of the change log.
type Change struct {
	ID       int64                      `json:"id"`
	RecordID string                     `json:"record_id"`
	Kind     string                     `json:"kind"`
	Op       string                     `json:"op"`
	Before   map[string]json.RawMessage `json:"before"`
	After    map[string]json.RawMessage `json:"after"`
	User     string                     `json:"user"`
	Source   string                     `json:"source"`
	Undone   bool                       `json:"undone"`
	At       time.Time                  `json:"at"`
	Label    string                     `json:"label"` // what the record is called now
}

// Changes lists a car's changes, newest first, before an id (0 = from the newest).
func (s *Store) Changes(ctx context.Context, user, carID string, before int64, limit int) ([]Change, error) {
	if _, err := s.Role(ctx, user, carID); err != nil {
		return nil, err
	}
	rows, _ := s.db.Query(ctx, `SELECT c.id, c.record_id, c.kind, c.op, c.before, c.after, coalesce(u.name, ''), c.source, c.undone, c.at,
			coalesce(r.data->>'title', r.data->>'name', r.data->>'route', r.data->>'manufacturer', r.data->>'station', '')
		FROM changes c LEFT JOIN users u ON u.id = c.user_id LEFT JOIN records r ON r.car_id = c.car_id AND r.id = c.record_id
		WHERE c.car_id = $1 AND ($2 = 0 OR c.id < $2) ORDER BY c.id DESC LIMIT $3`, carID, before, limit)
	return pgx.CollectRows(rows, pgx.RowToStructByPos[Change])
}

// Undo takes back a change where its values are still in place. With onlySource, changes
// from elsewhere are refused.
func (s *Store) Undo(ctx context.Context, user, source, carID string, id int64, onlySource string) (r Record, err error) {
	err = pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		if _, err := lockCar(ctx, tx, user, carID, true); err != nil {
			return err
		}
		var record, op, from string
		var before, after map[string]json.RawMessage
		var undone bool
		if err := tx.QueryRow(ctx, `SELECT record_id, op, source, before, after, undone FROM changes WHERE car_id = $1 AND id = $2`, carID, id).
			Scan(&record, &op, &from, &before, &after, &undone); err != nil {
			return one(err)
		}
		if onlySource != "" && from != onlySource {
			return ErrForbidden
		}
		cur, err := getRecord(ctx, tx, carID, record)
		if err != nil {
			return err
		}
		m := Mutation{ID: "undo-" + NewID(), CarID: carID, RecordID: record, Kind: cur.Kind}
		switch {
		case undone:
			return fmt.Errorf("%w: already undone", ErrConflict)
		case op == "create" && cur.Kind == car.KindCar:
			return fmt.Errorf("%w: delete the car instead", ErrConflict)
		case op == "create":
			m.Delete = true
		case op == "update":
			var data map[string]json.RawMessage
			if err := json.Unmarshal(cur.Data, &data); err != nil {
				return err
			}
			m.Patch = map[string]json.RawMessage{}
			for k, v := range after {
				now, err := canonical(data[k])
				if err != nil {
					return err
				}
				was, err := canonical(v)
				if err != nil {
					return err
				}
				if bytes.Equal(now, was) {
					m.Patch[k] = before[k]
				}
			}
			if len(m.Patch) == 0 || cur.Deleted {
				return fmt.Errorf("%w: it was changed again since", ErrConflict)
			}
		}
		if r, err = write(ctx, tx, user, source, cur, true, m); err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `UPDATE changes SET undone = true WHERE id = $1`, id)
		return err
	})
	return r, err
}

// DeletedCars lists the deleted cars a user owns.
func (s *Store) DeletedCars(ctx context.Context, user string) ([]Record, error) {
	rows, _ := s.db.Query(ctx, `SELECT r.id, r.car_id, r.kind, r.data, r.seq, r.deleted, r.updated_at FROM records r
		JOIN cars c ON c.id = r.car_id AND r.id = c.id JOIN members m ON m.car_id = c.id AND m.user_id = $1 AND m.role = 'owner'
		WHERE c.deleted_at IS NOT NULL ORDER BY c.deleted_at DESC`, user)
	return pgx.CollectRows(rows, scanRecord)
}

// RestoreCar brings a deleted car back.
func (s *Store) RestoreCar(ctx context.Context, user, id string) error {
	return pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `UPDATE cars SET deleted_at = NULL WHERE id = $1 AND deleted_at IS NOT NULL
			AND EXISTS (SELECT FROM members WHERE car_id = $1 AND user_id = $2 AND role = 'owner')`, id, user)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return ErrNotFound
		}
		_, err = apply(ctx, tx, user, SourceWeb, Mutation{ID: "restore-" + NewID(), CarID: id, RecordID: id, Kind: car.KindCar})
		return err
	})
}
