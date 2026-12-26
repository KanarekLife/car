package store

import (
	"context"
	"encoding/json"
	"time"

	"github.com/jackc/pgx/v5"
)

// User is a person, known by the subject of the sign-in service.
type User struct {
	ID    string          `json:"id"`
	Name  string          `json:"name"`
	Prefs json.RawMessage `json:"prefs"`
}

// UpsertUser finds or creates the user of a verified token.
func (s *Store) UpsertUser(ctx context.Context, subject, name string) (u User, err error) {
	err = s.db.QueryRow(ctx, `INSERT INTO users (id, subject, name) VALUES ($1, $2, coalesce(nullif($3, ''), 'User'))
		ON CONFLICT (subject) DO UPDATE SET name = coalesce(nullif($3, ''), users.name)
		RETURNING id, name, prefs`, NewID(), subject, name).Scan(&u.ID, &u.Name, &u.Prefs)
	return u, err
}

// SetPrefs replaces a user's preferences.
func (s *Store) SetPrefs(ctx context.Context, user string, prefs json.RawMessage) error {
	return s.affected(ctx, `UPDATE users SET prefs = $2 WHERE id = $1`, user, prefs)
}

// AddSession stores a browser session.
func (s *Store) AddSession(ctx context.Context, hash, user string, expires time.Time) error {
	if _, err := s.db.Exec(ctx, `DELETE FROM sessions WHERE expires_at < now()`); err != nil {
		return err
	}
	_, err := s.db.Exec(ctx, `INSERT INTO sessions (token_hash, user_id, expires_at) VALUES ($1, $2, $3)`, hash, user, expires)
	return err
}

// SessionUser is the user of a valid session.
func (s *Store) SessionUser(ctx context.Context, hash string) (u User, err error) {
	err = s.db.QueryRow(ctx, `SELECT u.id, u.name, u.prefs FROM sessions s JOIN users u ON u.id = s.user_id
		WHERE s.token_hash = $1 AND s.expires_at > now()`, hash).Scan(&u.ID, &u.Name, &u.Prefs)
	return u, one(err)
}

// DeleteSession signs a browser out.
func (s *Store) DeleteSession(ctx context.Context, hash string) error {
	_, err := s.db.Exec(ctx, `DELETE FROM sessions WHERE token_hash = $1`, hash)
	return err
}

// Device is a phone that is signed in.
type Device struct {
	ID         string    `json:"id"`
	Name       string    `json:"name"`
	AppVersion string    `json:"app_version"`
	CreatedAt  time.Time `json:"created_at"`
	LastUsedAt time.Time `json:"last_used_at"`
}

// AddLoginCode stores the one-time code that a phone swaps for its token.
func (s *Store) AddLoginCode(ctx context.Context, hash, user, challenge, device string, expires time.Time) error {
	if _, err := s.db.Exec(ctx, `DELETE FROM login_codes WHERE expires_at < now()`); err != nil {
		return err
	}
	_, err := s.db.Exec(ctx, `INSERT INTO login_codes (code_hash, user_id, challenge, device_name, expires_at) VALUES ($1, $2, $3, $4, $5)`,
		hash, user, challenge, device, expires)
	return err
}

// TakeLoginCode uses a code up, whatever the caller then makes of it.
func (s *Store) TakeLoginCode(ctx context.Context, hash string) (user, challenge, device string, err error) {
	err = s.db.QueryRow(ctx, `DELETE FROM login_codes WHERE code_hash = $1 AND expires_at > now() RETURNING user_id, challenge, device_name`, hash).
		Scan(&user, &challenge, &device)
	return user, challenge, device, one(err)
}

// AddDevice stores a phone's token.
func (s *Store) AddDevice(ctx context.Context, user, name, hash, version string) (string, error) {
	id := NewID()
	_, err := s.db.Exec(ctx, `INSERT INTO devices (id, user_id, name, token_hash, app_version) VALUES ($1, $2, $3, $4, $5)`, id, user, name, hash, version)
	return id, err
}

// DeviceUser is the user of a phone's token.
func (s *Store) DeviceUser(ctx context.Context, hash, version string) (u User, device string, err error) {
	err = s.db.QueryRow(ctx, `SELECT u.id, u.name, u.prefs, d.id FROM devices d JOIN users u ON u.id = d.user_id WHERE d.token_hash = $1`, hash).
		Scan(&u.ID, &u.Name, &u.Prefs, &device)
	if err != nil {
		return u, "", one(err)
	}
	_, err = s.db.Exec(ctx, `UPDATE devices SET last_used_at = now(), app_version = coalesce(nullif($2, ''), app_version)
		WHERE id = $1 AND (last_used_at < now() - interval '5 minutes' OR app_version <> $2)`, device, version)
	return u, device, err
}

// Devices lists a user's phones.
func (s *Store) Devices(ctx context.Context, user string) ([]Device, error) {
	rows, _ := s.db.Query(ctx, `SELECT id, name, app_version, created_at, last_used_at FROM devices WHERE user_id = $1 ORDER BY last_used_at DESC`, user)
	return pgx.CollectRows(rows, pgx.RowToStructByPos[Device])
}

// DeleteDevice signs a phone out.
func (s *Store) DeleteDevice(ctx context.Context, user, id string) error {
	return s.affected(ctx, `DELETE FROM devices WHERE user_id = $1 AND id = $2`, user, id)
}
