INSERT INTO catalog.amenities (code, created_at, updated_at)
VALUES ('PARKING', now(), now()), ('RESTROOMS', now(), now()), ('CHANGING_ROOMS', now(), now()),
       ('LIGHTING', now(), now()), ('DRINKING_WATER', now(), now()), ('ACCESSIBLE_ENTRANCE', now(), now())
ON CONFLICT (code) DO NOTHING;
