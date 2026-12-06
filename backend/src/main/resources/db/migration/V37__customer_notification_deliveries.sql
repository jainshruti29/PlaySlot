CREATE TABLE notification.customer_deliveries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    source_id uuid NOT NULL,
    recipient_id uuid NOT NULL REFERENCES identity.users(id),
    booking_id uuid REFERENCES booking.bookings(id),
    refund_id uuid REFERENCES payment.refunds(id),
    template varchar(24) NOT NULL CHECK (template IN ('REGISTRATION', 'BOOKING_CONFIRMATION', 'CANCELLATION', 'REFUND')),
    channel varchar(8) NOT NULL DEFAULT 'EMAIL' CHECK (channel IN ('EMAIL', 'SMS')),
    sms_destination varchar(16),
    status varchar(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    lease_token uuid,
    finished_at timestamptz,
    UNIQUE (source_id, recipient_id, template, channel),
    CHECK ((template = 'REGISTRATION') = (booking_id IS NULL)),
    CHECK ((template = 'REFUND') = (refund_id IS NOT NULL)),
    CHECK ((channel = 'EMAIL' AND sms_destination IS NULL)
        OR (channel = 'SMS' AND sms_destination IS NOT NULL AND sms_destination ~ '^[+][1-9][0-9]{7,14}$')),
    CHECK ((status = 'PENDING') = (finished_at IS NULL))
);

CREATE INDEX customer_deliveries_due_idx ON notification.customer_deliveries (next_attempt_at, id)
    WHERE status = 'PENDING';

CREATE FUNCTION notification.queue_booking_email() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO notification.customer_deliveries (source_id, recipient_id, booking_id, refund_id, template)
    SELECT e.event_id, b.customer_user_id, b.id,
        CASE WHEN e.event_type = 'REFUND_SUCCEEDED' THEN e.source_id END,
        CASE e.event_type
            WHEN 'BOOKING_CONFIRMED' THEN 'BOOKING_CONFIRMATION'
            WHEN 'BOOKING_CANCELLED' THEN 'CANCELLATION'
            WHEN 'REFUND_SUCCEEDED' THEN 'REFUND'
        END
    FROM notification.business_outbox e JOIN booking.bookings b ON b.id = e.booking_id
    WHERE e.event_id = NEW.event_id AND b.customer_user_id IS NOT NULL
        AND e.event_type IN ('BOOKING_CONFIRMED', 'BOOKING_CANCELLED', 'REFUND_SUCCEEDED')
    ON CONFLICT (source_id, recipient_id, template, channel) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER queue_booking_email AFTER INSERT ON notification.published_business_events
FOR EACH ROW EXECUTE FUNCTION notification.queue_booking_email();
