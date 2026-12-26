package store

import (
	"context"
	"fmt"
	"time"

	"github.com/jackc/pgx/v5"
)

// Member is a person with access to a car.
type Member struct {
	UserID string `json:"user_id"`
	Name   string `json:"name"`
	Role   string `json:"role"`
}

// Members lists who has access to a car.
func (s *Store) Members(ctx context.Context, user, carID string) ([]Member, error) {
	if _, err := s.Role(ctx, user, carID); err != nil {
		return nil, err
	}
	rows, _ := s.db.Query(ctx, `SELECT u.id, u.name, m.role FROM members m JOIN users u ON u.id = m.user_id WHERE m.car_id = $1 ORDER BY m.role = 'owner' DESC, u.name`, carID)
	return pgx.CollectRows(rows, pgx.RowToStructByPos[Member])
}

// SetMember changes someone's role, or removes them when role is empty. Owners may do that
// to anyone, others may only leave. A car keeps at least one owner.
func (s *Store) SetMember(ctx context.Context, user, carID, member, role string) error {
	return pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		mine, err := lockCar(ctx, tx, user, carID, false)
		if err != nil {
			return err
		}
		if mine != "owner" && (role != "" || member != user) {
			return ErrForbidden
		}
		sql, args := `DELETE FROM members WHERE car_id = $1 AND user_id = $2`, []any{carID, member}
		if role != "" {
			sql, args = `UPDATE members SET role = $3 WHERE car_id = $1 AND user_id = $2`, append(args, role)
		}
		tag, err := tx.Exec(ctx, sql, args...)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return ErrNotFound
		}
		var owners int
		if err := tx.QueryRow(ctx, `SELECT count(*) FROM members WHERE car_id = $1 AND role = 'owner'`, carID).Scan(&owners); err != nil {
			return err
		}
		if owners == 0 {
			return fmt.Errorf("%w: a car needs an owner", ErrConflict)
		}
		return nil
	})
}

// AddInvite stores an invitation link of an owner.
func (s *Store) AddInvite(ctx context.Context, user, carID, hash, role string, expires time.Time) error {
	mine, err := s.Role(ctx, user, carID)
	if err != nil {
		return err
	}
	if mine != "owner" {
		return ErrForbidden
	}
	if _, err := s.db.Exec(ctx, `DELETE FROM invites WHERE expires_at < now()`); err != nil {
		return err
	}
	_, err = s.db.Exec(ctx, `INSERT INTO invites (code_hash, car_id, role, created_by, expires_at) VALUES ($1, $2, $3, $4, $5)`, hash, carID, role, user, expires)
	return err
}

// Invite is what an invitation offers.
type Invite struct {
	CarID string `json:"car_id"`
	Car   string `json:"car"`
	From  string `json:"from"`
	Role  string `json:"role"`
}

// GetInvite reads an invitation without using it.
func (s *Store) GetInvite(ctx context.Context, hash string) (i Invite, err error) {
	err = s.db.QueryRow(ctx, `SELECT i.car_id, r.data->>'name', u.name, i.role FROM invites i JOIN cars c ON c.id = i.car_id AND c.deleted_at IS NULL
		JOIN records r ON r.car_id = c.id AND r.id = c.id JOIN users u ON u.id = i.created_by
		WHERE i.code_hash = $1 AND i.expires_at > now()`, hash).Scan(&i.CarID, &i.Car, &i.From, &i.Role)
	return i, one(err)
}

// AcceptInvite uses an invitation up. Someone who has access already keeps their role.
func (s *Store) AcceptInvite(ctx context.Context, user, hash string) (carID string, err error) {
	err = pgx.BeginFunc(ctx, s.db, func(tx pgx.Tx) error {
		var role string
		if err := tx.QueryRow(ctx, `DELETE FROM invites WHERE code_hash = $1 AND expires_at > now() RETURNING car_id, role`, hash).Scan(&carID, &role); err != nil {
			return one(err)
		}
		_, err := tx.Exec(ctx, `INSERT INTO members (car_id, user_id, role) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING`, carID, user, role)
		return err
	})
	return carID, err
}

// File is an attachment, such as an invoice.
type File struct {
	Name string
	Mime string
	Data []byte
}

// AddFile stores an attachment; storing the same id again changes nothing.
func (s *Store) AddFile(ctx context.Context, user, carID, id string, f File) error {
	role, err := s.Role(ctx, user, carID)
	if err != nil {
		return err
	}
	if role == "viewer" {
		return ErrForbidden
	}
	_, err = s.db.Exec(ctx, `INSERT INTO files (car_id, id, name, mime, data) VALUES ($1, $2, $3, $4, $5) ON CONFLICT DO NOTHING`, carID, id, f.Name, f.Mime, f.Data)
	return err
}

// GetFile reads an attachment.
func (s *Store) GetFile(ctx context.Context, user, carID, id string) (f File, err error) {
	if _, err := s.Role(ctx, user, carID); err != nil {
		return f, err
	}
	err = s.db.QueryRow(ctx, `SELECT name, mime, data FROM files WHERE car_id = $1 AND id = $2`, carID, id).Scan(&f.Name, &f.Mime, &f.Data)
	return f, one(err)
}
