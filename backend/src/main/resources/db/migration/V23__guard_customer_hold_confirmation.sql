CREATE FUNCTION booking.guard_customer_confirmation() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    deadline timestamptz;
BEGIN
    IF NEW.channel <> 'CUSTOMER' THEN
        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PENDING_PAYMENT' THEN
            RAISE EXCEPTION 'Customer bookings must start pending payment' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.confirmed_at IS DISTINCT FROM OLD.confirmed_at
        AND NOT (OLD.status = 'PENDING_PAYMENT' AND NEW.status = 'CONFIRMED') THEN
        RAISE EXCEPTION 'Customer confirmation time can only be set on confirmation' USING ERRCODE = '23514';
    END IF;

    IF OLD.status = 'PENDING_PAYMENT' AND NEW.status = 'CONFIRMED' THEN
        SELECT h.expires_at INTO deadline
        FROM booking.slot_holds h
        JOIN booking.court_claims c ON c.id = h.claim_id AND c.booking_id = h.booking_id
        WHERE h.booking_id = OLD.id AND c.released_at IS NULL;

        IF deadline IS NULL OR clock_timestamp() >= deadline THEN
            RAISE EXCEPTION 'Confirmation requires an unexpired customer hold'
                USING ERRCODE = '23514', CONSTRAINT = 'customer_confirmation_requires_live_hold';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER booking_customer_confirmation_guard
BEFORE INSERT OR UPDATE ON booking.bookings
FOR EACH ROW EXECUTE FUNCTION booking.guard_customer_confirmation();
