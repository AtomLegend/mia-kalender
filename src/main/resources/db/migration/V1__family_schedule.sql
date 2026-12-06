CREATE TABLE family_member (
    id text PRIMARY KEY,
    display_name text NOT NULL,
    caregiver boolean NOT NULL,
    access_version bigint NOT NULL DEFAULT 0
);

CREATE TABLE invitation (
    token_hash text PRIMARY KEY,
    member_id text NOT NULL REFERENCES family_member(id),
    expires_at timestamptz NOT NULL,
    used_at timestamptz
);

CREATE TABLE spring_session (
    primary_id char(36) PRIMARY KEY,
    session_id char(36) NOT NULL UNIQUE,
    creation_time bigint NOT NULL,
    last_access_time bigint NOT NULL,
    max_inactive_interval integer NOT NULL,
    expiry_time bigint NOT NULL,
    principal_name varchar(100)
);

CREATE INDEX spring_session_expiry ON spring_session(expiry_time);
CREATE INDEX spring_session_principal ON spring_session(principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id char(36) NOT NULL REFERENCES spring_session(primary_id) ON DELETE CASCADE,
    attribute_name varchar(200) NOT NULL,
    attribute_bytes bytea NOT NULL,
    PRIMARY KEY (session_primary_id, attribute_name)
);

CREATE TABLE schedule_revision (
    id integer PRIMARY KEY CHECK (id = 1),
    revision bigint NOT NULL
);

INSERT INTO schedule_revision VALUES (1, 0);

CREATE TABLE care_shift (
    id uuid PRIMARY KEY,
    starts_at timestamp NOT NULL,
    ends_at timestamp NOT NULL CHECK (ends_at > starts_at),
    caregivers text[] NOT NULL CHECK (cardinality(caregivers) > 0),
    note text NOT NULL,
    weekly boolean NOT NULL,
    last_date date
);

CREATE TABLE shift_exception (
    series_id uuid NOT NULL REFERENCES care_shift(id) ON DELETE CASCADE,
    slot date NOT NULL,
    starts_at timestamp,
    ends_at timestamp,
    caregivers text[],
    note text,
    PRIMARY KEY (series_id, slot)
);
