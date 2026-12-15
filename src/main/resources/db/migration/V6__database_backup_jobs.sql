CREATE TABLE backup_job (
    kind text NOT NULL CHECK (kind IN ('backup', 'mail')),
    scheduled_date date NOT NULL,
    first_started_at timestamptz NOT NULL,
    last_started_at timestamptz NOT NULL,
    next_attempt_at timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0),
    status text NOT NULL CHECK (status IN ('running', 'retry', 'success', 'failed')),
    PRIMARY KEY (kind, scheduled_date)
);

CREATE TABLE backup_activation (
    id integer PRIMARY KEY CHECK (id = 1),
    started_on date NOT NULL
);
