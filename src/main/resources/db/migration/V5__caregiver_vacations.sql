CREATE TABLE caregiver_vacation (
    id uuid PRIMARY KEY,
    caregiver_id text NOT NULL REFERENCES family_member(id) ON DELETE CASCADE,
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 120),
    from_date date NOT NULL,
    to_date date NOT NULL,
    CHECK (from_date <= to_date)
);

CREATE INDEX caregiver_vacation_dates ON caregiver_vacation (from_date, to_date);
