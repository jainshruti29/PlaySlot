CREATE TABLE identity.users (
    id uuid PRIMARY KEY,
    email_normalized varchar(254) COLLATE "C" NOT NULL,
    password_hash text NOT NULL CHECK (btrim(password_hash) <> ''),
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT users_email_unique UNIQUE (email_normalized),
    CONSTRAINT users_email_canonical CHECK (
        email_normalized = lower(email_normalized)
        AND email_normalized ~ '^[!-~]+$'
        AND email_normalized ~ '^[^@]+@[^@]+$'
    ),
    CHECK (updated_at >= created_at)
);

CREATE TABLE identity.roles (
    code varchar(16) PRIMARY KEY CHECK (code IN ('CUSTOMER', 'PARTNER', 'ADMIN')),
    display_name varchar(80) NOT NULL CHECK (btrim(display_name) <> '')
);

INSERT INTO identity.roles (code, display_name)
VALUES ('CUSTOMER', 'Customer'), ('PARTNER', 'Venue partner'), ('ADMIN', 'Platform administrator');

CREATE TABLE identity.user_roles (
    user_id uuid NOT NULL REFERENCES identity.users (id),
    role_code varchar(16) NOT NULL REFERENCES identity.roles (code),
    granted_by uuid REFERENCES identity.users (id),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    revoked_at timestamptz,
    PRIMARY KEY (user_id, role_code),
    CHECK (updated_at >= created_at),
    CHECK (revoked_at IS NULL OR revoked_at >= created_at)
);

CREATE INDEX user_roles_active_role_idx
    ON identity.user_roles (role_code, user_id) WHERE revoked_at IS NULL;

CREATE TABLE identity.refresh_sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES identity.users (id),
    issued_at timestamptz NOT NULL,
    idle_expires_at timestamptz NOT NULL,
    absolute_expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    revocation_reason varchar(32),
    CHECK (issued_at < idle_expires_at AND idle_expires_at <= absolute_expires_at),
    CHECK (
        (revoked_at IS NULL AND revocation_reason IS NULL)
        OR (revoked_at IS NOT NULL AND revoked_at >= issued_at AND revocation_reason IS NOT NULL
            AND revocation_reason IN ('LOGOUT', 'REPLAY', 'ACCOUNT_DISABLED', 'CREDENTIAL_RESET', 'ADMINISTRATIVE'))
    )
);

CREATE INDEX refresh_sessions_user_idx ON identity.refresh_sessions (user_id);
CREATE INDEX refresh_sessions_expiry_idx ON identity.refresh_sessions (absolute_expires_at);

CREATE TABLE identity.refresh_tokens (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES identity.refresh_sessions (id),
    credential_digest bytea NOT NULL UNIQUE CHECK (octet_length(credential_digest) = 32),
    issued_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz,
    predecessor_id uuid UNIQUE,
    UNIQUE (id, session_id),
    FOREIGN KEY (predecessor_id, session_id) REFERENCES identity.refresh_tokens (id, session_id),
    CHECK (issued_at < expires_at),
    CHECK (consumed_at IS NULL OR consumed_at >= issued_at),
    CHECK (predecessor_id IS NULL OR predecessor_id <> id)
);

CREATE UNIQUE INDEX refresh_tokens_one_unconsumed_idx
    ON identity.refresh_tokens (session_id) WHERE consumed_at IS NULL;
CREATE INDEX refresh_tokens_session_idx ON identity.refresh_tokens (session_id);
