CREATE TABLE availability.slots (
    id uuid PRIMARY KEY,
    court_id uuid NOT NULL REFERENCES catalog.courts(id),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    status varchar(16) NOT NULL DEFAULT 'ACTIVE',
    price_paise bigint,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    withdrawn_at timestamptz,
    CONSTRAINT slots_valid_interval CHECK (
        isfinite(starts_at) AND isfinite(ends_at) AND starts_at < ends_at
    ),
    CONSTRAINT slots_valid_status CHECK (
        (status = 'ACTIVE' AND withdrawn_at IS NULL)
        OR (status = 'WITHDRAWN' AND withdrawn_at IS NOT NULL
            AND isfinite(withdrawn_at) AND withdrawn_at >= created_at)
    ),
    CONSTRAINT slots_valid_price CHECK (price_paise BETWEEN 0 AND 9007199254740991),
    CONSTRAINT slots_valid_audit_times CHECK (
        isfinite(created_at) AND isfinite(updated_at) AND updated_at >= created_at
    ),
    CONSTRAINT slots_court_identity_unique UNIQUE (court_id, starts_at, ends_at),
    CONSTRAINT slots_id_court_unique UNIQUE (id, court_id),
    CONSTRAINT slots_no_active_court_overlap EXCLUDE USING gist (
        court_id WITH =,
        tstzrange(starts_at, ends_at, '[)') WITH &&
    ) WHERE (status = 'ACTIVE')
);

COMMENT ON COLUMN availability.slots.status IS
    'Generation status. Holds and reservations are tracked independently by Booking.';
COMMENT ON COLUMN availability.slots.price_paise IS
    'Optional indicative slot price in INR paise. Quotes provide authoritative prices.';
