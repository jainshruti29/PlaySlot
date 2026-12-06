ALTER TABLE venue.onboarding_audit
    ADD COLUMN previous_approval_state varchar(24),
    ADD COLUMN resulting_approval_state varchar(24),
    ADD COLUMN resulting_version bigint CHECK (resulting_version >= 0);

CREATE INDEX venue_review_history_idx ON venue.onboarding_audit (venue_id, id DESC)
    WHERE venue_id IS NOT NULL;

CREATE SCHEMA notification;

CREATE TABLE notification.venue_decision_email (
    decision_id bigint NOT NULL REFERENCES venue.onboarding_audit(id),
    recipient_id uuid NOT NULL REFERENCES identity.users(id),
    status varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    lease_token uuid,
    delivered_at timestamptz,
    PRIMARY KEY (decision_id, recipient_id),
    CHECK ((status = 'SENT') = (delivered_at IS NOT NULL))
);

CREATE INDEX venue_decision_email_due_idx ON notification.venue_decision_email (next_attempt_at, decision_id, recipient_id)
    WHERE status = 'PENDING';
