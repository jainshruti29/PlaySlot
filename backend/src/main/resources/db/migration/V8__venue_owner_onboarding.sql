CREATE TABLE venue.owner_applications (
    user_id uuid PRIMARY KEY REFERENCES identity.users(id),
    status varchar(16) NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    submitted_at timestamptz NOT NULL,
    decided_at timestamptz,
    decided_by uuid REFERENCES identity.users(id),
    CHECK ((status = 'PENDING' AND decided_at IS NULL AND decided_by IS NULL)
        OR (status <> 'PENDING' AND decided_at IS NOT NULL AND decided_at >= submitted_at
            AND decided_by IS NOT NULL AND decided_by <> user_id))
);

CREATE TABLE venue.onboarding_reviewers (
    user_id uuid PRIMARY KEY REFERENCES identity.users(id)
);

CREATE TABLE venue.onboarding_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id uuid NOT NULL REFERENCES identity.users(id),
    applicant_id uuid REFERENCES identity.users(id),
    venue_id uuid REFERENCES catalog.venues(id),
    action varchar(32) NOT NULL,
    reason_code varchar(64),
    recorded_at timestamptz NOT NULL,
    CHECK ((applicant_id IS NOT NULL) <> (venue_id IS NOT NULL))
);

CREATE TABLE venue.onboarding_commands (
    actor_id uuid NOT NULL REFERENCES identity.users(id),
    operation varchar(64) NOT NULL,
    command_key varchar(128) NOT NULL,
    request_hash bytea NOT NULL CHECK (octet_length(request_hash) = 32),
    response jsonb,
    PRIMARY KEY (actor_id, operation, command_key)
);
