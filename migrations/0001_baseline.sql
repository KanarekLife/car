CREATE TABLE users (
    id         TEXT PRIMARY KEY,
    subject    TEXT NOT NULL UNIQUE,
    name       TEXT NOT NULL,
    prefs      JSONB NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE sessions (
    token_hash TEXT PRIMARY KEY,
    user_id    TEXT NOT NULL REFERENCES users ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE devices (
    id           TEXT PRIMARY KEY,
    user_id      TEXT NOT NULL REFERENCES users ON DELETE CASCADE,
    name         TEXT NOT NULL,
    token_hash   TEXT NOT NULL UNIQUE,
    app_version  TEXT NOT NULL DEFAULT '',
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE login_codes (
    code_hash   TEXT PRIMARY KEY,
    user_id     TEXT NOT NULL REFERENCES users ON DELETE CASCADE,
    challenge   TEXT NOT NULL,
    device_name TEXT NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL
);

CREATE TABLE cars (
    id         TEXT PRIMARY KEY,
    counter    BIGINT NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE members (
    car_id  TEXT NOT NULL REFERENCES cars ON DELETE CASCADE,
    user_id TEXT NOT NULL REFERENCES users ON DELETE CASCADE,
    role    TEXT NOT NULL CHECK (role IN ('owner', 'editor', 'viewer')),
    PRIMARY KEY (car_id, user_id)
);
CREATE INDEX members_user ON members (user_id);

CREATE TABLE invites (
    code_hash  TEXT PRIMARY KEY,
    car_id     TEXT NOT NULL REFERENCES cars ON DELETE CASCADE,
    role       TEXT NOT NULL CHECK (role IN ('editor', 'viewer')),
    created_by TEXT NOT NULL REFERENCES users ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE records (
    car_id     TEXT NOT NULL REFERENCES cars ON DELETE CASCADE,
    id         TEXT NOT NULL,
    kind       TEXT NOT NULL,
    data       JSONB NOT NULL,
    seq        BIGINT NOT NULL,
    deleted    BOOLEAN NOT NULL DEFAULT false,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (car_id, id)
);
CREATE INDEX records_seq ON records (car_id, seq);

-- before and after hold only the fields a change touched; a missing field is null.
CREATE TABLE changes (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    car_id      TEXT NOT NULL REFERENCES cars ON DELETE CASCADE,
    record_id   TEXT NOT NULL,
    kind        TEXT NOT NULL,
    op          TEXT NOT NULL CHECK (op IN ('create', 'update', 'delete')),
    before      JSONB NOT NULL,
    after       JSONB NOT NULL,
    user_id     TEXT REFERENCES users ON DELETE SET NULL,
    source      TEXT NOT NULL,
    mutation_id TEXT NOT NULL,
    undone      BOOLEAN NOT NULL DEFAULT false,
    at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (car_id, mutation_id)
);
CREATE INDEX changes_car ON changes (car_id, id DESC);

CREATE TABLE files (
    car_id     TEXT NOT NULL REFERENCES cars ON DELETE CASCADE,
    id         TEXT NOT NULL,
    name       TEXT NOT NULL,
    mime       TEXT NOT NULL,
    data       BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (car_id, id)
);
