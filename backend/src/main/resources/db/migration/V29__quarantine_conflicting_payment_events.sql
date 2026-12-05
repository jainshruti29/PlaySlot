CREATE TABLE payment.payment_event_conflicts (
    provider_account_id uuid NOT NULL,
    provider_event_id varchar(160) COLLATE "C" NOT NULL,
    conflicting_body_sha256 bytea NOT NULL CHECK (octet_length(conflicting_body_sha256) = 32),
    observed_at timestamptz NOT NULL DEFAULT now() CHECK (isfinite(observed_at)),
    PRIMARY KEY (provider_account_id, provider_event_id, conflicting_body_sha256),
    FOREIGN KEY (provider_account_id, provider_event_id)
        REFERENCES payment.payment_events (provider_account_id, provider_event_id)
);
