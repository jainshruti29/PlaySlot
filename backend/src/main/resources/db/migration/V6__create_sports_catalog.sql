CREATE TABLE catalog.sports (
    id uuid PRIMARY KEY,
    code varchar(40) NOT NULL,
    name varchar(100) NOT NULL CHECK (name = btrim(name) AND name <> ''),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now() CHECK (updated_at >= created_at),
    CONSTRAINT sports_code_unique UNIQUE (code),
    CONSTRAINT sports_code_canonical CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$')
);

INSERT INTO catalog.sports (id, code, name) VALUES
    ('8f50e8a6-b983-498c-b2b4-502534a08301', 'cricket', 'Cricket'),
    ('8f50e8a6-b983-498c-b2b4-502534a08302', 'football', 'Football'),
    ('8f50e8a6-b983-498c-b2b4-502534a08303', 'badminton', 'Badminton'),
    ('8f50e8a6-b983-498c-b2b4-502534a08304', 'tennis', 'Tennis'),
    ('8f50e8a6-b983-498c-b2b4-502534a08305', 'basketball', 'Basketball'),
    ('8f50e8a6-b983-498c-b2b4-502534a08306', 'pickleball', 'Pickleball');
