CREATE TABLE catalog.venue_schedules (
    id uuid PRIMARY KEY,
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    revision bigint NOT NULL CHECK (revision > 0),
    effective_from date NOT NULL CHECK (isfinite(effective_from)),
    time_zone varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (venue_id, revision),
    UNIQUE (venue_id, effective_from)
);

CREATE TABLE catalog.schedule_windows (
    schedule_id uuid NOT NULL REFERENCES catalog.venue_schedules(id),
    iso_weekday smallint NOT NULL CHECK (iso_weekday BETWEEN 1 AND 7),
    opens_minute smallint NOT NULL,
    closes_minute smallint NOT NULL,
    CHECK (0 <= opens_minute AND opens_minute < closes_minute AND closes_minute <= 1440),
    EXCLUDE USING gist (
        schedule_id WITH =, iso_weekday WITH =, int4range(opens_minute, closes_minute, '[)') WITH &&
    )
);

CREATE TABLE catalog.venue_date_exceptions (
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    local_date date NOT NULL CHECK (isfinite(local_date)),
    closed boolean NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (venue_id, local_date)
);

CREATE TABLE catalog.venue_exception_windows (
    venue_id uuid NOT NULL,
    local_date date NOT NULL,
    opens_minute smallint NOT NULL,
    closes_minute smallint NOT NULL,
    FOREIGN KEY (venue_id, local_date) REFERENCES catalog.venue_date_exceptions,
    CHECK (0 <= opens_minute AND opens_minute < closes_minute AND closes_minute <= 1440),
    EXCLUDE USING gist (
        venue_id WITH =, local_date WITH =, int4range(opens_minute, closes_minute, '[)') WITH &&
    )
);

ALTER TABLE catalog.courts ADD CONSTRAINT courts_venue_scope UNIQUE (venue_id, id);

CREATE TABLE catalog.venue_closures (
    id uuid PRIMARY KEY,
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    court_id uuid,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    reason varchar(160) NOT NULL CHECK (btrim(reason) <> ''),
    created_at timestamptz NOT NULL DEFAULT now(),
    cancelled_at timestamptz,
    FOREIGN KEY (venue_id, court_id) REFERENCES catalog.courts(venue_id, id),
    CHECK (isfinite(starts_at) AND isfinite(ends_at) AND starts_at < ends_at),
    EXCLUDE USING gist (
        venue_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&
    ) WHERE (court_id IS NULL AND cancelled_at IS NULL),
    EXCLUDE USING gist (
        court_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&
    ) WHERE (court_id IS NOT NULL AND cancelled_at IS NULL)
);
CREATE INDEX venue_closures_calendar_idx ON catalog.venue_closures (venue_id, starts_at, id)
    WHERE cancelled_at IS NULL;
