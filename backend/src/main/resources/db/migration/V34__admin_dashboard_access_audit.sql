CREATE SCHEMA administration;

CREATE TABLE administration.dashboard_access (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_user_id uuid NOT NULL REFERENCES identity.users(id),
    section varchar(24) NOT NULL CHECK (section IN ('SUMMARY', 'VENUES', 'BOOKINGS', 'PAYMENT_EXCEPTIONS')),
    page integer CHECK (page BETWEEN 0 AND 10000),
    accessed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK ((section = 'SUMMARY') = (page IS NULL))
);

CREATE INDEX dashboard_access_actor_idx ON administration.dashboard_access (actor_user_id, accessed_at DESC);
CREATE INDEX venues_admin_recent_idx ON catalog.venues (created_at DESC, id DESC);
CREATE INDEX bookings_admin_recent_idx ON booking.bookings (created_at DESC, id DESC);
