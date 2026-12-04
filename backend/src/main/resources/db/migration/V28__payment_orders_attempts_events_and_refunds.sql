CREATE TABLE payment.provider_accounts (
    id uuid PRIMARY KEY,
    provider_code varchar(32) COLLATE "C" NOT NULL CHECK (provider_code ~ '^[A-Z][A-Z0-9_]{0,31}$'),
    merchant_reference varchar(160) COLLATE "C" NOT NULL
        CHECK (merchant_reference <> '' AND merchant_reference = btrim(merchant_reference)),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider_code, merchant_reference),
    CHECK (isfinite(created_at) AND isfinite(updated_at) AND updated_at >= created_at)
);

CREATE TABLE payment.payment_orders (
    id uuid PRIMARY KEY,
    booking_id uuid NOT NULL UNIQUE REFERENCES booking.bookings(id),
    provider_account_id uuid NOT NULL REFERENCES payment.provider_accounts(id),
    order_operation_id uuid NOT NULL UNIQUE,
    provider_order_id varchar(160) COLLATE "C"
        CHECK (provider_order_id <> '' AND provider_order_id = btrim(provider_order_id)),
    amount_paise bigint NOT NULL CHECK (amount_paise BETWEEN 1 AND 9007199254740991),
    currency varchar(3) NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
    status varchar(24) NOT NULL CHECK (
        status IN ('ORDER_PENDING', 'ORDER_READY', 'ORDER_UNKNOWN', 'CAPTURED', 'FAILED')
    ),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider_account_id, provider_order_id),
    UNIQUE (id, provider_account_id),
    CHECK (status NOT IN ('ORDER_READY', 'CAPTURED') OR provider_order_id IS NOT NULL),
    CHECK (isfinite(created_at) AND isfinite(updated_at) AND updated_at >= created_at)
);

CREATE TABLE payment.payment_events (
    provider_account_id uuid NOT NULL REFERENCES payment.provider_accounts(id),
    provider_event_id varchar(160) COLLATE "C" NOT NULL
        CHECK (provider_event_id <> '' AND provider_event_id = btrim(provider_event_id)),
    event_type varchar(80) NOT NULL CHECK (event_type ~ '^[a-zA-Z0-9_.-]{1,80}$'),
    body_sha256 bytea NOT NULL CHECK (octet_length(body_sha256) = 32),
    provider_order_id varchar(160) COLLATE "C",
    provider_payment_id varchar(160) COLLATE "C",
    provider_refund_id varchar(160) COLLATE "C",
    status varchar(16) NOT NULL DEFAULT 'RECEIVED' CHECK (status IN ('RECEIVED', 'VERIFIED', 'IGNORED', 'REJECTED')),
    failure_code varchar(64) CHECK (failure_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    received_at timestamptz NOT NULL DEFAULT now(),
    processed_at timestamptz,
    PRIMARY KEY (provider_account_id, provider_event_id),
    CHECK (provider_order_id <> '' AND provider_order_id = btrim(provider_order_id)),
    CHECK (provider_payment_id <> '' AND provider_payment_id = btrim(provider_payment_id)),
    CHECK (provider_refund_id <> '' AND provider_refund_id = btrim(provider_refund_id)),
    CHECK ((status = 'RECEIVED') = (processed_at IS NULL)),
    CHECK ((status = 'REJECTED') = (failure_code IS NOT NULL)),
    CHECK (isfinite(received_at) AND (processed_at IS NULL OR
        (isfinite(processed_at) AND processed_at >= received_at)))
);

CREATE INDEX payment_events_received_idx ON payment.payment_events (received_at, provider_account_id, provider_event_id)
    WHERE status = 'RECEIVED';

CREATE FUNCTION payment.protect_event_evidence() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.provider_account_id, NEW.provider_event_id, NEW.event_type, NEW.body_sha256,
        NEW.provider_order_id, NEW.provider_payment_id, NEW.provider_refund_id, NEW.received_at)
       IS DISTINCT FROM
       (OLD.provider_account_id, OLD.provider_event_id, OLD.event_type, OLD.body_sha256,
        OLD.provider_order_id, OLD.provider_payment_id, OLD.provider_refund_id, OLD.received_at) THEN
        RAISE EXCEPTION 'Payment event evidence is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER payment_event_evidence_immutable BEFORE UPDATE ON payment.payment_events
FOR EACH ROW EXECUTE FUNCTION payment.protect_event_evidence();

CREATE TABLE payment.payment_attempts (
    id uuid PRIMARY KEY,
    order_id uuid NOT NULL,
    provider_account_id uuid NOT NULL,
    provider_payment_id varchar(160) COLLATE "C" NOT NULL
        CHECK (provider_payment_id <> '' AND provider_payment_id = btrim(provider_payment_id)),
    source_event_id varchar(160) COLLATE "C",
    status varchar(16) NOT NULL CHECK (status IN ('AUTHORIZED', 'CAPTURED', 'FAILED')),
    amount_paise bigint NOT NULL CHECK (amount_paise BETWEEN 1 AND 9007199254740991),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    captured_paise bigint CHECK (captured_paise BETWEEN 1 AND amount_paise),
    observed_at timestamptz NOT NULL,
    verified_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (order_id, provider_account_id) REFERENCES payment.payment_orders (id, provider_account_id),
    FOREIGN KEY (provider_account_id, source_event_id)
        REFERENCES payment.payment_events (provider_account_id, provider_event_id),
    UNIQUE (provider_account_id, provider_payment_id),
    UNIQUE (id, provider_account_id, currency, captured_paise),
    CHECK ((status = 'CAPTURED') = (captured_paise IS NOT NULL)),
    CHECK (status <> 'CAPTURED' OR verified_at IS NOT NULL),
    CHECK (isfinite(observed_at) AND (verified_at IS NULL OR (isfinite(verified_at) AND verified_at >= observed_at))),
    CHECK (isfinite(created_at) AND isfinite(updated_at) AND updated_at >= created_at)
);

CREATE INDEX payment_attempts_order_idx ON payment.payment_attempts (order_id, created_at, id);

CREATE TABLE payment.refunds (
    id uuid PRIMARY KEY,
    payment_attempt_id uuid NOT NULL,
    provider_account_id uuid NOT NULL,
    operation_id uuid NOT NULL UNIQUE,
    decision_id uuid NOT NULL,
    provider_refund_id varchar(160) COLLATE "C"
        CHECK (provider_refund_id <> '' AND provider_refund_id = btrim(provider_refund_id)),
    reason_code varchar(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    amount_paise bigint NOT NULL CHECK (amount_paise BETWEEN 1 AND captured_paise),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    captured_paise bigint NOT NULL CHECK (captured_paise BETWEEN 1 AND 9007199254740991),
    status varchar(16) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'SUBMITTED', 'UNKNOWN', 'SUCCEEDED', 'FAILED')),
    verified_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (payment_attempt_id, provider_account_id, currency, captured_paise)
        REFERENCES payment.payment_attempts (id, provider_account_id, currency, captured_paise),
    UNIQUE (payment_attempt_id, decision_id),
    UNIQUE (provider_account_id, provider_refund_id),
    CHECK (status NOT IN ('SUBMITTED', 'SUCCEEDED') OR provider_refund_id IS NOT NULL),
    CHECK (status <> 'SUCCEEDED' OR verified_at IS NOT NULL),
    CHECK (isfinite(created_at) AND isfinite(updated_at) AND updated_at >= created_at),
    CHECK (verified_at IS NULL OR (isfinite(verified_at) AND verified_at BETWEEN created_at AND updated_at))
);

CREATE INDEX refunds_attempt_status_idx ON payment.refunds (payment_attempt_id, status);
