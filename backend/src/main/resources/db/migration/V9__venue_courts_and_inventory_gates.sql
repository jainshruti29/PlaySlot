CREATE TABLE catalog.courts (
    id uuid PRIMARY KEY,
    venue_id uuid NOT NULL REFERENCES catalog.venues(id),
    name varchar(120) NOT NULL CHECK (name = btrim(name) AND name <> ''),
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'RETIRED')),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL CHECK (updated_at >= created_at)
);
CREATE INDEX courts_venue_idx ON catalog.courts (venue_id, status, id);

CREATE TABLE catalog.court_sports (
    court_id uuid NOT NULL REFERENCES catalog.courts(id),
    sport_id uuid NOT NULL REFERENCES catalog.sports(id),
    enabled boolean NOT NULL DEFAULT true,
    PRIMARY KEY (court_id, sport_id)
);
CREATE INDEX court_sports_sport_idx ON catalog.court_sports (sport_id, court_id);

CREATE TABLE booking.court_inventory_gates (
    court_id uuid PRIMARY KEY REFERENCES catalog.courts(id),
    created_at timestamptz NOT NULL
);
