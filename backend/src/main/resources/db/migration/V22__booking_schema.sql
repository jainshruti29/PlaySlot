CREATE TABLE booking.bookings (
    id uuid PRIMARY KEY,
    court_id uuid NOT NULL,
    sport_id uuid NOT NULL,
    customer_user_id uuid REFERENCES identity.users(id),
    created_by uuid NOT NULL REFERENCES identity.users(id),
    quote_id uuid UNIQUE,
    channel varchar(16) NOT NULL CHECK (channel IN ('CUSTOMER', 'WALK_IN')),
    status varchar(24) NOT NULL CHECK (
        status IN ('PENDING_PAYMENT', 'CONFIRMED', 'EXPIRED', 'CANCELLED', 'COMPLETED')
    ),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    total_paise bigint NOT NULL CHECK (total_paise BETWEEN 0 AND 9007199254740991),
    currency varchar(3) NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
    cancellation_policy_snapshot jsonb NOT NULL CHECK (
        jsonb_typeof(cancellation_policy_snapshot) = 'object'
        AND coalesce(cancellation_policy_snapshot->>'version', '') ~ '^[1-9][0-9]*$'
    ),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    confirmed_at timestamptz,
    cancelled_at timestamptz,
    cancelled_by uuid REFERENCES identity.users(id),
    cancellation_reason varchar(120),
    FOREIGN KEY (court_id, sport_id) REFERENCES catalog.court_sports(court_id, sport_id),
    UNIQUE (id, court_id),
    CHECK (
        (channel = 'CUSTOMER' AND customer_user_id IS NOT NULL AND customer_user_id = created_by
            AND quote_id IS NOT NULL AND total_paise > 0)
        OR (channel = 'WALK_IN' AND quote_id IS NULL AND status NOT IN ('PENDING_PAYMENT', 'EXPIRED'))
    ),
    CHECK (isfinite(starts_at) AND isfinite(ends_at) AND starts_at < ends_at),
    CHECK (isfinite(created_at) AND isfinite(updated_at) AND updated_at >= created_at),
    CHECK (confirmed_at IS NULL OR (isfinite(confirmed_at) AND confirmed_at BETWEEN created_at AND updated_at)),
    CHECK (status NOT IN ('CONFIRMED', 'COMPLETED') OR confirmed_at IS NOT NULL),
    CHECK (status NOT IN ('PENDING_PAYMENT', 'EXPIRED') OR confirmed_at IS NULL),
    CHECK (
        (status = 'CANCELLED' AND cancelled_at IS NOT NULL AND isfinite(cancelled_at)
            AND cancelled_at BETWEEN coalesce(confirmed_at, created_at) AND updated_at
            AND cancelled_by IS NOT NULL AND cancellation_reason IS NOT NULL AND btrim(cancellation_reason) <> '')
        OR (status <> 'CANCELLED' AND cancelled_at IS NULL AND cancelled_by IS NULL AND cancellation_reason IS NULL)
    )
);
CREATE INDEX bookings_customer_history_idx ON booking.bookings (customer_user_id, created_at DESC, id DESC);

ALTER TABLE availability.slots ADD CONSTRAINT slots_booking_snapshot_key
    UNIQUE (id, court_id, starts_at, ends_at);

CREATE TABLE booking.booking_items (
    booking_id uuid NOT NULL,
    court_id uuid NOT NULL,
    item_no integer NOT NULL CHECK (item_no > 0),
    slot_id uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    amount_paise bigint NOT NULL CHECK (amount_paise BETWEEN 0 AND 9007199254740991),
    pricing_revision_id uuid REFERENCES pricing.court_rate_revisions(id),
    PRIMARY KEY (booking_id, item_no),
    UNIQUE (booking_id, slot_id),
    FOREIGN KEY (booking_id, court_id) REFERENCES booking.bookings(id, court_id),
    FOREIGN KEY (slot_id, court_id, starts_at, ends_at)
        REFERENCES availability.slots(id, court_id, starts_at, ends_at)
);
CREATE INDEX booking_items_slot_idx ON booking.booking_items (slot_id, booking_id);

ALTER TABLE booking.court_claims
    ADD COLUMN booking_id uuid,
    ADD CONSTRAINT court_claims_one_per_booking UNIQUE (booking_id),
    ADD CONSTRAINT court_claims_hold_reference_key UNIQUE (id, booking_id),
    ADD CONSTRAINT court_claims_booking_scope_fk FOREIGN KEY (booking_id, court_id)
        REFERENCES booking.bookings (id, court_id),
    ADD CONSTRAINT court_claims_maintenance_unlinked CHECK (kind <> 'MAINTENANCE' OR booking_id IS NULL);

CREATE TABLE booking.slot_holds (
    booking_id uuid PRIMARY KEY,
    claim_id uuid NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (claim_id, booking_id) REFERENCES booking.court_claims (id, booking_id),
    CHECK (isfinite(created_at) AND isfinite(expires_at) AND expires_at > created_at)
);
CREATE INDEX slot_holds_expiry_idx ON booking.slot_holds (expires_at, booking_id);

CREATE TABLE booking.idempotency_records (
    actor_id uuid NOT NULL REFERENCES identity.users(id),
    operation varchar(32) NOT NULL CHECK (operation IN ('RESERVE', 'WALK_IN', 'CANCEL')),
    target_id uuid NOT NULL,
    operation_key varchar(128) NOT NULL CHECK (btrim(operation_key) = operation_key AND operation_key <> ''),
    request_hash bytea NOT NULL CHECK (octet_length(request_hash) = 32),
    booking_id uuid REFERENCES booking.bookings(id),
    response_status smallint,
    response_body jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (actor_id, operation, target_id, operation_key),
    CHECK (
        (booking_id IS NULL AND response_status IS NULL AND response_body IS NULL)
        OR (booking_id IS NOT NULL AND response_status IS NOT NULL AND response_status BETWEEN 200 AND 299
            AND response_body IS NOT NULL AND jsonb_typeof(response_body) = 'object')
    )
);

CREATE FUNCTION booking.reject_snapshot_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Booking snapshots are immutable' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER booking_items_immutable BEFORE UPDATE OR DELETE ON booking.booking_items
FOR EACH ROW EXECUTE FUNCTION booking.reject_snapshot_change();
CREATE TRIGGER slot_holds_immutable BEFORE UPDATE OR DELETE ON booking.slot_holds
FOR EACH ROW EXECUTE FUNCTION booking.reject_snapshot_change();

CREATE FUNCTION booking.protect_booking_snapshot() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.id, NEW.court_id, NEW.sport_id, NEW.customer_user_id, NEW.created_by, NEW.quote_id,
        NEW.channel, NEW.starts_at, NEW.ends_at, NEW.total_paise, NEW.currency,
        NEW.cancellation_policy_snapshot, NEW.created_at)
        IS DISTINCT FROM
       (OLD.id, OLD.court_id, OLD.sport_id, OLD.customer_user_id, OLD.created_by, OLD.quote_id,
        OLD.channel, OLD.starts_at, OLD.ends_at, OLD.total_paise, OLD.currency,
        OLD.cancellation_policy_snapshot, OLD.created_at) THEN
        RAISE EXCEPTION 'Booking snapshots are immutable' USING ERRCODE = '23514';
    END IF;

    IF NEW.status <> OLD.status AND NOT (
        (OLD.status = 'PENDING_PAYMENT' AND NEW.status IN ('CONFIRMED', 'EXPIRED', 'CANCELLED'))
        OR (OLD.status = 'CONFIRMED' AND NEW.status IN ('CANCELLED', 'COMPLETED'))
    ) THEN
        RAISE EXCEPTION 'Invalid booking status transition' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER booking_snapshot_immutable BEFORE UPDATE ON booking.bookings
FOR EACH ROW EXECUTE FUNCTION booking.protect_booking_snapshot();

CREATE FUNCTION booking.assert_complete_booking(target uuid) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    root booking.bookings%ROWTYPE;
    claim booking.court_claims%ROWTYPE;
    hold booking.slot_holds%ROWTYPE;
    item_total numeric;
    item_start timestamptz;
    item_end timestamptz;
    invalid_order boolean;
BEGIN
    SELECT * INTO root FROM booking.bookings WHERE id = target;
    IF NOT FOUND THEN
        RETURN;
    END IF;

    SELECT sum(amount_paise), min(starts_at), max(ends_at),
        bool_or(item_no <> seq OR (seq > 1 AND previous_end <> starts_at))
    INTO item_total, item_start, item_end, invalid_order
    FROM (
        SELECT *, row_number() OVER item_order AS seq, lag(ends_at) OVER item_order AS previous_end
        FROM booking.booking_items WHERE booking_id = target
        WINDOW item_order AS (ORDER BY item_no)
    ) AS items;

    IF item_total IS DISTINCT FROM root.total_paise OR item_start IS DISTINCT FROM root.starts_at
        OR item_end IS DISTINCT FROM root.ends_at OR invalid_order THEN
        RAISE EXCEPTION 'Booking items must be consecutive and match its bounds and total' USING ERRCODE = '23514';
    END IF;

    SELECT * INTO claim FROM booking.court_claims WHERE booking_id = target;
    IF NOT FOUND OR claim.starts_at <> root.starts_at OR claim.ends_at <> root.ends_at
        OR (root.status IN ('PENDING_PAYMENT', 'CONFIRMED')) <> (claim.released_at IS NULL)
        OR (root.status IN ('PENDING_PAYMENT', 'EXPIRED') AND claim.kind <> 'HELD')
        OR (root.status IN ('CONFIRMED', 'COMPLETED') AND claim.kind <> 'BOOKED')
        OR (root.status = 'CANCELLED' AND (root.confirmed_at IS NOT NULL) <> (claim.kind = 'BOOKED')) THEN
        RAISE EXCEPTION 'Booking claim must match its interval and lifecycle state' USING ERRCODE = '23514';
    END IF;

    SELECT * INTO hold FROM booking.slot_holds WHERE booking_id = target;
    IF root.channel = 'CUSTOMER' THEN
        IF NOT FOUND OR hold.expires_at > root.starts_at
            OR (claim.kind = 'HELD' AND claim.hold_expires_at <> hold.expires_at) THEN
            RAISE EXCEPTION 'Customer booking must retain its original hold deadline' USING ERRCODE = '23514';
        END IF;
    ELSIF FOUND THEN
        RAISE EXCEPTION 'Walk-in booking cannot have an online hold' USING ERRCODE = '23514';
    END IF;
END;
$$;

CREATE FUNCTION booking.check_booking_aggregate() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME = 'bookings' THEN
        PERFORM booking.assert_complete_booking(NEW.id);
    ELSE
        IF TG_OP IN ('UPDATE', 'DELETE') AND OLD.booking_id IS NOT NULL THEN
            PERFORM booking.assert_complete_booking(OLD.booking_id);
        END IF;
        IF TG_OP <> 'DELETE' AND NEW.booking_id IS NOT NULL THEN
            PERFORM booking.assert_complete_booking(NEW.booking_id);
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER booking_root_complete AFTER INSERT OR UPDATE ON booking.bookings
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION booking.check_booking_aggregate();
CREATE CONSTRAINT TRIGGER booking_items_complete AFTER INSERT ON booking.booking_items
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION booking.check_booking_aggregate();
CREATE CONSTRAINT TRIGGER booking_hold_complete AFTER INSERT ON booking.slot_holds
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION booking.check_booking_aggregate();
CREATE CONSTRAINT TRIGGER booking_claim_complete AFTER INSERT OR UPDATE OR DELETE ON booking.court_claims
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION booking.check_booking_aggregate();

CREATE FUNCTION booking.check_command_receipt() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM booking.idempotency_records r
        WHERE r.actor_id = NEW.actor_id AND r.operation = NEW.operation AND r.target_id = NEW.target_id
          AND r.operation_key = NEW.operation_key AND r.booking_id IS NOT NULL
    ) THEN
        RAISE EXCEPTION 'Idempotency receipt must be completed in the command transaction' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER booking_command_receipt_complete AFTER INSERT OR UPDATE ON booking.idempotency_records
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION booking.check_command_receipt();

CREATE FUNCTION booking.protect_command_receipt() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.booking_id IS NOT NULL OR
        (NEW.actor_id, NEW.operation, NEW.target_id, NEW.operation_key, NEW.request_hash, NEW.created_at)
        IS DISTINCT FROM (OLD.actor_id, OLD.operation, OLD.target_id, OLD.operation_key, OLD.request_hash, OLD.created_at) THEN
        RAISE EXCEPTION 'Idempotency fingerprint and completed receipt are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER booking_command_receipt_immutable BEFORE UPDATE ON booking.idempotency_records
FOR EACH ROW EXECUTE FUNCTION booking.protect_command_receipt();
