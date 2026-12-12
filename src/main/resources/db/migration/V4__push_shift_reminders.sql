CREATE TABLE reminder_preference (
    member_id text PRIMARY KEY REFERENCES family_member(id) ON DELETE CASCADE,
    enabled boolean NOT NULL,
    days_before integer NOT NULL CHECK (days_before BETWEEN 0 AND 7),
    reminder_time time NOT NULL
);

CREATE TABLE push_device (
    endpoint text PRIMARY KEY,
    member_id text NOT NULL REFERENCES family_member(id) ON DELETE CASCADE,
    public_key text NOT NULL,
    auth_secret text NOT NULL,
    last_test timestamptz
);

CREATE INDEX push_device_member ON push_device(member_id);

CREATE TABLE push_key_pair (
    id integer PRIMARY KEY CHECK (id = 1),
    public_key text NOT NULL,
    private_key text NOT NULL
);

CREATE TABLE push_delivery (
    endpoint text NOT NULL REFERENCES push_device(endpoint) ON DELETE CASCADE,
    shift_id uuid NOT NULL,
    slot text NOT NULL,
    sent_state text,
    blocked_state text,
    starts_at timestamptz NOT NULL,
    retry_at timestamptz NOT NULL,
    PRIMARY KEY (endpoint, shift_id, slot)
);
