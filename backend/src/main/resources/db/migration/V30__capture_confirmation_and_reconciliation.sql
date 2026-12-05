ALTER TABLE payment.payment_events
    ADD COLUMN verification_attempts integer NOT NULL DEFAULT 0 CHECK (verification_attempts >= 0),
    ADD COLUMN next_verification_at timestamptz NOT NULL DEFAULT now() CHECK (isfinite(next_verification_at));

CREATE INDEX payment_capture_events_due_idx
    ON payment.payment_events (next_verification_at, received_at, provider_account_id, provider_event_id)
    WHERE status = 'RECEIVED' AND event_type IN ('payment.captured', 'order.paid');

CREATE TABLE booking.capture_applications (
    booking_id uuid PRIMARY KEY REFERENCES booking.bookings(id),
    payment_attempt_id uuid NOT NULL UNIQUE REFERENCES payment.payment_attempts(id),
    applied_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK (isfinite(applied_at))
);

CREATE TABLE payment.capture_reconciliation (
    provider_account_id uuid NOT NULL,
    provider_event_id varchar(160) COLLATE "C" NOT NULL,
    payment_attempt_id uuid REFERENCES payment.payment_attempts(id),
    reason_code varchar(32) NOT NULL CHECK (reason_code IN (
        'HOLD_UNAVAILABLE','EXTRA_CAPTURE','AMOUNT_MISMATCH','PROVIDER_MISMATCH',
        'PROVIDER_REFUNDED','VERIFICATION_UNRESOLVED'
    )),
    opened_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK (isfinite(opened_at)),
    PRIMARY KEY (provider_account_id, provider_event_id),
    FOREIGN KEY (provider_account_id, provider_event_id)
        REFERENCES payment.payment_events(provider_account_id, provider_event_id)
);
CREATE UNIQUE INDEX capture_reconciliation_once_per_attempt_idx
    ON payment.capture_reconciliation (payment_attempt_id) WHERE payment_attempt_id IS NOT NULL;

ALTER TABLE booking.outbox_events
    DROP CONSTRAINT outbox_events_event_type_check,
    ADD CONSTRAINT outbox_events_event_type_check
        CHECK (event_type IN ('BOOKING_CANCELLED', 'REFUND_REQUIRED', 'BOOKING_CONFIRMED'));
