CREATE SCHEMA IF NOT EXISTS search;

CREATE TABLE search.indicative_offers (
    court_id uuid NOT NULL,
    sport_id uuid NOT NULL,
    starts_at timestamptz NOT NULL CHECK (isfinite(starts_at)),
    price_paise bigint NOT NULL CHECK (price_paise BETWEEN 0 AND 9007199254740991),
    fresh_until timestamptz NOT NULL CHECK (isfinite(fresh_until)),
    PRIMARY KEY (court_id, sport_id, starts_at),
    FOREIGN KEY (court_id, sport_id) REFERENCES catalog.court_sports(court_id, sport_id)
);

COMMENT ON TABLE search.indicative_offers IS
    'Search read model of public base prices for 60-minute court and sport offers';
