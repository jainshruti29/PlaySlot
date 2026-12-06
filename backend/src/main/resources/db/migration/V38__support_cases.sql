ALTER TABLE payment.payment_orders ADD CONSTRAINT payment_orders_booking_reference UNIQUE (id, booking_id);

CREATE TABLE administration.support_cases (
    id uuid PRIMARY KEY,
    booking_id uuid NOT NULL REFERENCES booking.bookings(id),
    payment_id uuid,
    category varchar(12) NOT NULL CHECK (category IN ('BOOKING', 'PAYMENT')),
    subject varchar(120) NOT NULL CHECK (length(btrim(subject)) > 0),
    description varchar(2000) NOT NULL CHECK (length(btrim(description)) > 0),
    status varchar(16) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED')),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    request_key varchar(128) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (booking_id, request_key),
    FOREIGN KEY (payment_id, booking_id) REFERENCES payment.payment_orders(id, booking_id),
    CHECK ((category = 'PAYMENT') = (payment_id IS NOT NULL)),
    CHECK (updated_at >= created_at)
);
CREATE INDEX support_cases_recent_idx ON administration.support_cases (created_at DESC, id DESC);

CREATE TABLE administration.support_case_history (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    case_id uuid NOT NULL REFERENCES administration.support_cases(id),
    actor_id uuid NOT NULL REFERENCES identity.users(id),
    actor_role varchar(10) NOT NULL CHECK (actor_role IN ('CUSTOMER', 'ADMIN')),
    event_type varchar(16) NOT NULL CHECK (event_type IN ('CREATED', 'STATUS_CHANGED', 'COMMENT_ADDED')),
    previous_status varchar(16),
    new_status varchar(16),
    message varchar(2000),
    request_key varchar(128),
    recorded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    UNIQUE (case_id, actor_id, request_key),
    CHECK ((event_type = 'COMMENT_ADDED') = (message IS NOT NULL AND request_key IS NOT NULL)),
    CHECK ((event_type = 'STATUS_CHANGED') = (previous_status IS NOT NULL AND new_status IS NOT NULL))
);
CREATE INDEX support_case_history_page_idx ON administration.support_case_history (case_id, id DESC);
