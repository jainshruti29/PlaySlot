CREATE TABLE booking.court_claims (
    id uuid PRIMARY KEY,
    court_id uuid NOT NULL REFERENCES booking.court_inventory_gates(court_id),
    kind varchar(16) NOT NULL CHECK (kind IN ('HELD', 'BOOKED', 'MAINTENANCE')),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    hold_expires_at timestamptz,
    released_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (isfinite(starts_at) AND isfinite(ends_at) AND starts_at < ends_at),
    CHECK ((kind = 'HELD' AND hold_expires_at IS NOT NULL AND isfinite(hold_expires_at))
        OR (kind <> 'HELD' AND hold_expires_at IS NULL)),
    CHECK (released_at IS NULL OR (isfinite(released_at) AND released_at >= created_at)),
    CONSTRAINT court_claims_no_active_overlap EXCLUDE USING gist (
        court_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&
    ) WHERE (released_at IS NULL)
);
