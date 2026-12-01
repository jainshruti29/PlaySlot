ALTER TABLE identity.users ADD COLUMN email_verified_at timestamptz;

CREATE TABLE identity.account_challenges (
    digest bytea PRIMARY KEY CHECK (octet_length(digest) = 32),
    user_id uuid NOT NULL REFERENCES identity.users(id),
    purpose varchar(16) NOT NULL CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD')),
    issued_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > issued_at),
    spent_at timestamptz CHECK (spent_at >= issued_at)
);

CREATE UNIQUE INDEX account_challenges_one_pending
    ON identity.account_challenges(user_id, purpose) WHERE spent_at IS NULL;

CREATE TABLE identity.challenge_limits (
    bucket bytea PRIMARY KEY CHECK (octet_length(bucket) = 32),
    window_started timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0)
);
