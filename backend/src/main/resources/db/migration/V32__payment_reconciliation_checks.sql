CREATE TABLE payment.reconciliation_checks (
    subject_type varchar(8) NOT NULL CHECK (subject_type IN ('ORDER', 'ATTEMPT', 'REFUND')),
    subject_id uuid NOT NULL,
    provider_account_id uuid NOT NULL REFERENCES payment.provider_accounts(id),
    next_check_at timestamptz NOT NULL,
    claim_token uuid NOT NULL,
    finding varchar(40),
    local_status varchar(24),
    provider_status varchar(24),
    checked_at timestamptz,
    opened_at timestamptz,
    resolved_at timestamptz,
    PRIMARY KEY (subject_type, subject_id)
);

CREATE INDEX reconciliation_checks_open_idx
    ON payment.reconciliation_checks (provider_account_id, opened_at)
    WHERE finding IS NOT NULL AND resolved_at IS NULL;

CREATE INDEX reconciliation_orders_age_idx ON payment.payment_orders (provider_account_id, updated_at)
    WHERE status IN ('ORDER_PENDING', 'ORDER_READY', 'ORDER_UNKNOWN');
CREATE INDEX reconciliation_attempts_age_idx ON payment.payment_attempts (provider_account_id, updated_at);
CREATE INDEX reconciliation_refunds_age_idx ON payment.refunds (provider_account_id, updated_at);
