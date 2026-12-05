ALTER TABLE booking.bookings ADD CONSTRAINT booking_refund_policy_basis_points CHECK (
    NOT (cancellation_policy_snapshot ? 'refundBasisPoints') OR CASE
        WHEN jsonb_typeof(cancellation_policy_snapshot->'refundBasisPoints') = 'number'
            AND (cancellation_policy_snapshot->>'refundBasisPoints') ~ '^[0-9]{1,5}$'
        THEN (cancellation_policy_snapshot->>'refundBasisPoints')::integer <= 10000
        ELSE false
    END
);

ALTER TABLE payment.refunds
    ADD COLUMN dispatch_attempts integer NOT NULL DEFAULT 0 CHECK (dispatch_attempts >= 0),
    ADD COLUMN next_dispatch_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN lease_token uuid,
    ADD COLUMN lease_expires_at timestamptz,
    ADD CONSTRAINT refunds_dispatch_lease_pair CHECK ((lease_token IS NULL) = (lease_expires_at IS NULL));

CREATE INDEX refund_dispatch_due_idx ON payment.refunds (next_dispatch_at, id)
    WHERE status IN ('PENDING', 'UNKNOWN', 'SUBMITTED');

CREATE TABLE payment.refund_cancellation_receipts (
    event_id uuid PRIMARY KEY,
    processed_at timestamptz NOT NULL DEFAULT now()
);
