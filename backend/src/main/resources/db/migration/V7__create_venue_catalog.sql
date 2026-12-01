CREATE TABLE catalog.venues (
    id uuid PRIMARY KEY,
    name varchar(120) NOT NULL CHECK (name = btrim(name) AND name <> ''),
    address_line_1 varchar(120) NOT NULL CHECK (btrim(address_line_1) <> ''),
    address_line_2 varchar(120) CHECK (btrim(address_line_2) <> ''),
    locality varchar(80) NOT NULL CHECK (btrim(locality) <> ''),
    region varchar(80) NOT NULL CHECK (btrim(region) <> ''),
    postal_code varchar(20) NOT NULL CHECK (btrim(postal_code) <> ''),
    country_code varchar(2) NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    location public.geography(Point,4326) NOT NULL CHECK (NOT public.ST_IsEmpty(location::public.geometry)),
    time_zone varchar(64) NOT NULL CHECK (btrim(time_zone) <> ''),
    publication_state varchar(16) NOT NULL CHECK (publication_state IN ('DRAFT', 'PUBLISHED', 'WITHDRAWN')),
    approval_state varchar(24) NOT NULL CHECK (approval_state IN (
        'NOT_SUBMITTED', 'IN_REVIEW', 'APPROVED', 'CHANGES_REQUESTED', 'SUSPENDED'
    )),
    submitted_version bigint,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at),
    CHECK (publication_state <> 'PUBLISHED' OR approval_state = 'APPROVED'),
    CHECK (approval_state <> 'IN_REVIEW' OR submitted_version IS NOT NULL),
    CHECK (submitted_version IS NULL OR submitted_version BETWEEN 0 AND version)
);

CREATE INDEX venues_visible_location_idx ON catalog.venues USING gist (location)
    WHERE publication_state = 'PUBLISHED' AND approval_state = 'APPROVED';
CREATE INDEX venues_in_review_idx ON catalog.venues (updated_at, id) WHERE approval_state = 'IN_REVIEW';

CREATE TABLE catalog.venue_sports (
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    sport_id uuid NOT NULL REFERENCES catalog.sports(id),
    created_at timestamptz NOT NULL,
    PRIMARY KEY (venue_id, sport_id)
);
CREATE INDEX venue_sports_sport_idx ON catalog.venue_sports (sport_id, venue_id);

CREATE TABLE catalog.amenities (
    code varchar(32) PRIMARY KEY CHECK (code ~ '^[A-Z][A-Z0-9_]{0,31}$'),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at)
);

CREATE TABLE catalog.venue_amenities (
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    amenity_code varchar(32) NOT NULL REFERENCES catalog.amenities(code),
    created_at timestamptz NOT NULL,
    PRIMARY KEY (venue_id, amenity_code)
);
CREATE INDEX venue_amenities_code_idx ON catalog.venue_amenities (amenity_code, venue_id);

CREATE TABLE catalog.venue_media (
    id uuid PRIMARY KEY,
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    storage_key varchar(512) NOT NULL UNIQUE CHECK (btrim(storage_key) <> ''),
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'READY', 'REJECTED')),
    alt_text varchar(160) NOT NULL CHECK (btrim(alt_text) <> ''),
    position integer,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at),
    UNIQUE (venue_id, position) DEFERRABLE INITIALLY IMMEDIATE,
    CHECK (position IS NULL OR (position BETWEEN 0 AND 11 AND status = 'READY'))
);

CREATE TABLE venue.venue_memberships (
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    user_id uuid NOT NULL REFERENCES identity.users(id),
    venue_role varchar(16) NOT NULL CHECK (venue_role IN ('OWNER', 'MANAGER', 'OPERATOR')),
    granted_by uuid REFERENCES identity.users(id),
    revoked_at timestamptz,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at),
    PRIMARY KEY (venue_id, user_id),
    CHECK (revoked_at IS NULL OR revoked_at BETWEEN created_at AND updated_at)
);
CREATE INDEX venue_memberships_active_user_idx ON venue.venue_memberships (user_id, venue_id)
    WHERE revoked_at IS NULL;
CREATE INDEX venue_memberships_user_idx ON venue.venue_memberships (user_id);
CREATE INDEX venue_memberships_grantor_idx ON venue.venue_memberships (granted_by) WHERE granted_by IS NOT NULL;
