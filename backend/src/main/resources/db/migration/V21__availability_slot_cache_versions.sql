CREATE TABLE availability.court_slot_cache_versions (
    court_id uuid PRIMARY KEY REFERENCES catalog.courts(id) ON DELETE CASCADE,
    version uuid NOT NULL
);

CREATE FUNCTION availability.bump_court_slot_cache_version() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        INSERT INTO availability.court_slot_cache_versions (court_id, version)
        VALUES (OLD.court_id, gen_random_uuid())
        ON CONFLICT (court_id) DO UPDATE SET version = excluded.version;
    END IF;
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NEW.court_id <> OLD.court_id) THEN
        INSERT INTO availability.court_slot_cache_versions (court_id, version)
        VALUES (NEW.court_id, gen_random_uuid())
        ON CONFLICT (court_id) DO UPDATE SET version = excluded.version;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER slots_invalidate_day_cache
AFTER INSERT OR UPDATE OR DELETE ON availability.slots
FOR EACH ROW EXECUTE FUNCTION availability.bump_court_slot_cache_version();

INSERT INTO availability.court_slot_cache_versions (court_id, version)
SELECT court_id, gen_random_uuid()
FROM (SELECT DISTINCT court_id FROM availability.slots) AS courts;
