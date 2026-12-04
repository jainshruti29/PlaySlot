ALTER TABLE booking.bookings ADD CONSTRAINT bookings_cancellation_policy_fields CHECK (
    (NOT (cancellation_policy_snapshot ? 'customerCutoffHours') OR CASE
        WHEN jsonb_typeof(cancellation_policy_snapshot->'customerCutoffHours') = 'number'
            AND (cancellation_policy_snapshot->>'customerCutoffHours') ~ '^[0-9]{1,4}$'
        THEN (cancellation_policy_snapshot->>'customerCutoffHours')::integer <= 8760
        ELSE false
    END)
    AND (NOT (cancellation_policy_snapshot ? 'customerCancellationAllowed')
         OR jsonb_typeof(cancellation_policy_snapshot->'customerCancellationAllowed') = 'boolean')
);

CREATE TABLE booking.cancellation_audit (
    booking_id uuid PRIMARY KEY REFERENCES booking.bookings(id),
    actor_id uuid NOT NULL REFERENCES identity.users(id),
    actor_scope varchar(16) NOT NULL CHECK (actor_scope IN ('CUSTOMER', 'VENUE')),
    previous_status varchar(24) NOT NULL CHECK (previous_status IN ('PENDING_PAYMENT', 'CONFIRMED')),
    reason varchar(24) NOT NULL CHECK (reason IN ('CUSTOMER_REQUEST', 'VENUE_UNAVAILABLE', 'OTHER')),
    cancelled_at timestamptz NOT NULL CHECK (isfinite(cancelled_at)),
    customer_cutoff_at timestamptz CHECK (isfinite(customer_cutoff_at)),
    refund_required boolean NOT NULL
);

CREATE TRIGGER cancellation_audit_immutable BEFORE UPDATE OR DELETE ON booking.cancellation_audit
FOR EACH ROW EXECUTE FUNCTION booking.reject_snapshot_change();

CREATE TABLE booking.outbox_events (
    id uuid PRIMARY KEY,
    booking_id uuid NOT NULL REFERENCES booking.bookings(id),
    event_type varchar(32) NOT NULL CHECK (event_type IN ('BOOKING_CANCELLED', 'REFUND_REQUIRED')),
    occurred_at timestamptz NOT NULL CHECK (isfinite(occurred_at)),
    published_at timestamptz CHECK (published_at >= occurred_at),
    UNIQUE (booking_id, event_type)
);

CREATE INDEX booking_outbox_pending_idx ON booking.outbox_events (occurred_at, id)
    WHERE published_at IS NULL;
