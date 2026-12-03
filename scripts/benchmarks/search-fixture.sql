-- Run against a fresh, disposable database after applying Flyway migrations.
INSERT INTO catalog.venues (id, name, address_line_1, locality, region, postal_code, country_code,
    location, time_zone, publication_state, approval_state, created_at, updated_at)
SELECT md5('venue:' || n)::uuid, 'Benchmark venue ' || n, 'Court Road', 'Benchmark City', 'Test',
    '00000', 'IN', public.ST_SetSRID(public.ST_MakePoint(
        (CASE WHEN n <= 12000 THEN 77.59 ELSE 78.49 END) + ((n * 91 % 1009) - 504) / 4800.0,
        (CASE WHEN n <= 12000 THEN 12.97 ELSE 13.63 END) + ((n * 193 % 1013) - 506) / 4800.0
    ), 4326)::public.geography,
    'Asia/Kolkata', CASE WHEN n % 5 = 0 THEN 'DRAFT' ELSE 'PUBLISHED' END,
    'APPROVED', now(), now()
FROM generate_series(1, 15000) AS venue(n);

INSERT INTO catalog.courts (id, venue_id, name, status, resource_type, created_at, updated_at)
SELECT md5('court:' || n || ':' || c)::uuid, md5('venue:' || n)::uuid, 'Court ' || c,
    CASE WHEN (n + c) % 13 = 0 THEN 'INACTIVE' ELSE 'ACTIVE' END,
    CASE WHEN (n + c) % 3 = 0 THEN 'TURF' ELSE 'COURT' END, now(), now()
FROM generate_series(1, 15000) AS venue(n)
CROSS JOIN generate_series(1, 3) AS court(c);

INSERT INTO catalog.court_sports (court_id, sport_id, enabled)
SELECT md5('court:' || n || ':' || c)::uuid, s.id, (n + c) % 19 <> 0
FROM generate_series(1, 15000) AS venue(n)
CROSS JOIN generate_series(1, 3) AS court(c)
JOIN catalog.sports s ON s.code = (ARRAY['tennis', 'football', 'badminton', 'cricket'])[(n + c) % 4 + 1];

INSERT INTO catalog.venue_amenities (venue_id, amenity_code, created_at)
SELECT md5('venue:' || n)::uuid, a.code, now()
FROM generate_series(1, 15000) AS venue(n)
JOIN catalog.amenities a ON (a.code = 'PARKING' AND n % 3 <> 0) OR (a.code = 'LIGHTING' AND n % 7 < 4);

INSERT INTO search.indicative_offers (court_id, sport_id, starts_at, price_paise, fresh_until)
SELECT cs.court_id, cs.sport_id, timestamptz '2030-06-01 00:00:00+00' + hour * interval '1 hour',
    20000 + (n * 31 + c * 167 + hour * 317) % 150000,
    CASE WHEN n % 11 = 0 THEN timestamptz '2030-05-31 00:00:00+00'
         ELSE timestamptz '2030-06-08 00:00:00+00' END
FROM generate_series(1, 15000) AS venue(n)
CROSS JOIN generate_series(1, 3) AS court(c)
JOIN catalog.court_sports cs ON cs.court_id = md5('court:' || n || ':' || c)::uuid
CROSS JOIN generate_series(0, 167, 4) AS offer(hour)
WHERE n % 8 <> 0;

VACUUM (ANALYZE) catalog.venues, catalog.courts, catalog.court_sports, catalog.sports,
    catalog.venue_amenities, catalog.amenities, search.indicative_offers;
