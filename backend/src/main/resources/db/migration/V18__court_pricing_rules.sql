CREATE TABLE pricing.court_rate_revisions (
    id uuid PRIMARY KEY,
    court_id uuid NOT NULL,
    sport_id uuid NOT NULL,
    effective_from date NOT NULL CHECK (isfinite(effective_from)),
    duration_minutes smallint NOT NULL CHECK (duration_minutes IN (15, 30, 60)),
    base_paise bigint NOT NULL CHECK (base_paise BETWEEN 0 AND 9007199254740991),
    weekday_paise bigint CHECK (weekday_paise BETWEEN 0 AND 9007199254740991),
    weekend_paise bigint CHECK (weekend_paise BETWEEN 0 AND 9007199254740991),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT court_rate_effective_date_unique UNIQUE (court_id, sport_id, effective_from),
    FOREIGN KEY (court_id, sport_id) REFERENCES catalog.court_sports (court_id, sport_id)
);

CREATE TABLE pricing.court_peak_rates (
    revision_id uuid NOT NULL REFERENCES pricing.court_rate_revisions(id),
    iso_weekday smallint NOT NULL CHECK (iso_weekday BETWEEN 1 AND 7),
    start_minute integer NOT NULL,
    end_minute integer NOT NULL,
    price_paise bigint NOT NULL CHECK (price_paise BETWEEN 0 AND 9007199254740991),
    PRIMARY KEY (revision_id, iso_weekday, start_minute),
    CHECK (0 <= start_minute AND start_minute < end_minute AND end_minute <= 1440),
    CONSTRAINT court_peak_rates_no_overlap EXCLUDE USING gist (
        revision_id WITH =, iso_weekday WITH =, int4range(start_minute, end_minute, '[)') WITH &&
    )
);
