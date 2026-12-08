-- Spring Security 7 uses a different serialized security context.
DELETE FROM spring_session;

CREATE TABLE admin_account (
    id integer PRIMARY KEY CHECK (id = 1),
    username text NOT NULL UNIQUE,
    password_hash text NOT NULL,
    access_version bigint NOT NULL DEFAULT 0
);

CREATE TABLE admin_session (
    token_hash text PRIMARY KEY,
    account_id integer NOT NULL REFERENCES admin_account(id),
    access_version bigint NOT NULL,
    created_at timestamptz NOT NULL,
    last_seen_at timestamptz NOT NULL
);

CREATE INDEX admin_session_last_seen ON admin_session(last_seen_at);

CREATE TABLE admin_login_limit (
    source_ip inet PRIMARY KEY,
    window_ends_at timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts BETWEEN 1 AND 5)
);

CREATE INDEX admin_login_limit_expiry ON admin_login_limit(window_ends_at);
