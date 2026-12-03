CREATE TABLE catalog.court_date_exceptions (
    court_id uuid NOT NULL REFERENCES catalog.courts(id),
    local_date date NOT NULL CHECK (isfinite(local_date)),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (court_id, local_date)
);

CREATE TABLE catalog.court_exception_windows (
    court_id uuid NOT NULL,
    local_date date NOT NULL,
    opens_minute integer NOT NULL,
    closes_minute integer NOT NULL,
    FOREIGN KEY (court_id, local_date) REFERENCES catalog.court_date_exceptions ON DELETE CASCADE,
    CHECK (0 <= opens_minute AND opens_minute < closes_minute AND closes_minute <= 1440),
    EXCLUDE USING gist (
        court_id WITH =, local_date WITH =, int4range(opens_minute, closes_minute, '[)') WITH &&
    )
);

ALTER TABLE venue.onboarding_audit ADD COLUMN schedule_change jsonb
    CHECK (schedule_change IS NULL OR jsonb_typeof(schedule_change) = 'object');
