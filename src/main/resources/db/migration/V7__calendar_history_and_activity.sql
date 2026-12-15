CREATE TABLE calendar_history (
    id uuid PRIMARY KEY,
    changed_at timestamptz NOT NULL,
    actor_id text NOT NULL,
    actor_name text NOT NULL,
    event_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type IN ('shift', 'vacation')),
    action text NOT NULL CHECK (action IN ('added', 'edited', 'deleted')),
    scope text NOT NULL CHECK (scope IN ('event', 'occurrence', 'future')),
    event_date date NOT NULL,
    changes jsonb NOT NULL
);

CREATE INDEX calendar_history_newest ON calendar_history (changed_at DESC, id DESC);

ALTER TABLE family_member ADD COLUMN last_calendar_seen_at timestamptz;

CREATE TABLE family_session_activity (
    session_primary_id char(36) PRIMARY KEY REFERENCES spring_session(primary_id) ON DELETE CASCADE,
    device_label varchar(80),
    last_seen_at timestamptz NOT NULL
);
