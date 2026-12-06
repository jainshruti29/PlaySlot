CREATE TABLE notification.business_outbox (
    sequence bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    event_type varchar(32) NOT NULL,
    booking_id uuid NOT NULL,
    source_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL,
    status varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    lease_token uuid,
    last_error varchar(32),
    UNIQUE (event_type, source_id)
);

CREATE INDEX business_outbox_due_idx ON notification.business_outbox (next_attempt_at, sequence) WHERE status = 'PENDING';
CREATE INDEX business_outbox_failed_idx ON notification.business_outbox (sequence DESC) WHERE status = 'FAILED';

CREATE TABLE notification.published_business_events (
    event_id uuid PRIMARY KEY REFERENCES notification.business_outbox (event_id),
    published_at timestamptz NOT NULL
);

INSERT INTO notification.business_outbox (event_id, event_type, booking_id, source_id, occurred_at, status)
SELECT id, event_type, booking_id, id, occurred_at,
    CASE WHEN published_at IS NULL THEN 'PENDING' ELSE 'PUBLISHED' END
FROM booking.outbox_events ORDER BY occurred_at, id;

INSERT INTO notification.published_business_events (event_id, published_at)
SELECT id, published_at FROM booking.outbox_events WHERE published_at IS NOT NULL;

CREATE FUNCTION notification.queue_booking_outbox_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO notification.business_outbox (event_id, event_type, booking_id, source_id, occurred_at)
    VALUES (NEW.id, NEW.event_type, NEW.booking_id, NEW.id, NEW.occurred_at)
    ON CONFLICT (event_type, source_id) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER queue_booking_outbox_event AFTER INSERT ON booking.outbox_events
FOR EACH ROW EXECUTE FUNCTION notification.queue_booking_outbox_event();

CREATE FUNCTION notification.queue_booking_state_event() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE kind text;
BEGIN
    IF TG_OP = 'INSERT' AND NEW.status = 'PENDING_PAYMENT' THEN
        kind := 'BOOKING_HELD';
    ELSIF TG_OP = 'UPDATE' AND NEW.status = 'EXPIRED' AND OLD.status IS DISTINCT FROM NEW.status THEN
        kind := 'BOOKING_EXPIRED';
    ELSE
        RETURN NEW;
    END IF;
    INSERT INTO notification.business_outbox (event_type, booking_id, source_id, occurred_at)
    VALUES (kind, NEW.id, NEW.id, NEW.updated_at)
    ON CONFLICT (event_type, source_id) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER queue_booking_state_event AFTER INSERT OR UPDATE OF status ON booking.bookings
FOR EACH ROW EXECUTE FUNCTION notification.queue_booking_state_event();

CREATE FUNCTION notification.queue_payment_event() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE kind text;
DECLARE booking uuid;
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.status IS NOT DISTINCT FROM NEW.status THEN
        RETURN NEW;
    END IF;
    IF TG_TABLE_NAME = 'payment_orders' THEN
        kind := CASE NEW.status WHEN 'ORDER_READY' THEN 'PAYMENT_ORDER_READY'
            WHEN 'ORDER_UNKNOWN' THEN 'PAYMENT_ORDER_UNKNOWN' END;
        booking := NEW.booking_id;
    ELSIF TG_TABLE_NAME = 'payment_attempts' THEN
        kind := CASE NEW.status WHEN 'CAPTURED' THEN 'PAYMENT_CAPTURED' WHEN 'FAILED' THEN 'PAYMENT_FAILED' END;
        IF kind IS NOT NULL THEN
            SELECT o.booking_id INTO STRICT booking FROM payment.payment_orders o WHERE o.id = NEW.order_id;
        END IF;
    ELSIF TG_TABLE_NAME = 'refunds' THEN
        kind := CASE NEW.status WHEN 'SUCCEEDED' THEN 'REFUND_SUCCEEDED' WHEN 'FAILED' THEN 'REFUND_FAILED' END;
        IF kind IS NOT NULL THEN
            SELECT o.booking_id INTO STRICT booking FROM payment.payment_attempts a
            JOIN payment.payment_orders o ON o.id = a.order_id WHERE a.id = NEW.payment_attempt_id;
        END IF;
    END IF;
    IF kind IS NOT NULL THEN
        INSERT INTO notification.business_outbox (event_type, booking_id, source_id, occurred_at)
        VALUES (kind, booking, NEW.id, NEW.updated_at)
        ON CONFLICT (event_type, source_id) DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER queue_payment_order_event AFTER INSERT OR UPDATE OF status ON payment.payment_orders
FOR EACH ROW EXECUTE FUNCTION notification.queue_payment_event();
CREATE TRIGGER queue_payment_attempt_event AFTER INSERT OR UPDATE OF status ON payment.payment_attempts
FOR EACH ROW EXECUTE FUNCTION notification.queue_payment_event();
CREATE TRIGGER queue_refund_event AFTER INSERT OR UPDATE OF status ON payment.refunds
FOR EACH ROW EXECUTE FUNCTION notification.queue_payment_event();

CREATE VIEW notification.business_event_feed AS
SELECT e.event_id, e.event_type, e.booking_id, e.source_id, e.occurred_at, p.published_at
FROM notification.published_business_events p JOIN notification.business_outbox e USING (event_id);
