ALTER TABLE care_shift
    ADD COLUMN interval_weeks smallint NOT NULL DEFAULT 1,
    ADD CONSTRAINT care_shift_interval_check
        CHECK (interval_weeks = 1 OR (weekly AND interval_weeks = 2));
