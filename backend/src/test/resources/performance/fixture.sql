-- Disposable PS-096 fixtures. Search geometry spans two metro areas.
INSERT INTO catalog.venues (id, name, address_line_1, locality, region, postal_code, country_code,
    location, time_zone, publication_state, approval_state, created_at, updated_at)
SELECT md5('perf:venue:' || n)::uuid, 'Load venue ' || n, 'Court Road', 'Benchmark City', 'Test',
    '560001', 'IN', public.ST_SetSRID(public.ST_MakePoint(
        CASE WHEN n <= 2400 THEN 77.5946 ELSE 78.4867 END + ((n * 91 % 1009) - 504) / 4800.0,
        CASE WHEN n <= 2400 THEN 12.9716 ELSE 17.3850 END + ((n * 193 % 1013) - 506) / 4800.0
    ), 4326)::public.geography,
    'UTC', CASE WHEN n % 5 = 0 THEN 'DRAFT' ELSE 'PUBLISHED' END, 'APPROVED', now(), now()
FROM generate_series(1, 3000) AS venue(n);

INSERT INTO catalog.courts (id, venue_id, name, status, resource_type, created_at, updated_at)
SELECT md5('perf:court:' || n || ':' || c)::uuid, md5('perf:venue:' || n)::uuid, 'Court ' || c,
    CASE WHEN n > 2 AND (n + c) % 13 = 0 THEN 'INACTIVE' ELSE 'ACTIVE' END,
    'COURT', now(), now()
FROM generate_series(1, 3000) AS venue(n)
CROSS JOIN LATERAL generate_series(1, CASE WHEN n = 1 THEN 24 ELSE 3 END) AS court(c);

INSERT INTO catalog.court_sports (court_id, sport_id)
SELECT c.id, s.id FROM catalog.courts c CROSS JOIN catalog.sports s WHERE s.code = 'tennis';

INSERT INTO search.indicative_offers (court_id, sport_id, starts_at, price_paise, fresh_until)
SELECT court_id, sport_id, date_trunc('day', now()) + interval '1 day' + n * interval '4 hours',
    17500 + n * 500, now() + interval '3 days'
FROM catalog.court_sports CROSS JOIN generate_series(0, 11) AS hours(n);

-- The two availability venues have 24 and 3 courts, each open for 12 hourly slots.
INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
SELECT md5('perf:schedule:' || n)::uuid, md5('perf:venue:' || n)::uuid, 1, current_date, 'UTC'
FROM generate_series(1, 2) n;

INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
SELECT id, day, 480, 1200 FROM catalog.venue_schedules CROSS JOIN generate_series(1, 7) AS week(day);

INSERT INTO booking.court_inventory_gates (court_id, created_at)
SELECT id, now() FROM catalog.courts WHERE venue_id IN (md5('perf:venue:1')::uuid, md5('perf:venue:2')::uuid);

INSERT INTO availability.slots (id, court_id, starts_at, ends_at, generated_on)
SELECT md5('perf:slot:' || c.court_id || ':' || d || ':' || h)::uuid, c.court_id,
    ((current_date + d)::timestamp AT TIME ZONE 'UTC') + h * interval '1 hour',
    ((current_date + d)::timestamp AT TIME ZONE 'UTC') + (h + 1) * interval '1 hour', current_date + d
FROM booking.court_inventory_gates c CROSS JOIN generate_series(2, 4) AS days(d)
CROSS JOIN generate_series(8, 19) AS hours(h);

INSERT INTO pricing.court_rate_revisions (id, court_id, sport_id, effective_from, duration_minutes, base_paise)
SELECT md5('perf:rate:' || cs.court_id)::uuid, cs.court_id, cs.sport_id, current_date, 60, 25000
FROM catalog.court_sports cs JOIN booking.court_inventory_gates g ON g.court_id = cs.court_id;

ANALYZE;
