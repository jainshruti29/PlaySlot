CREATE TABLE availability.court_slot_grids (
    court_id uuid NOT NULL REFERENCES catalog.courts(id),
    effective_from date NOT NULL CHECK (isfinite(effective_from)),
    duration_minutes smallint NOT NULL CHECK (duration_minutes IN (15, 30, 60)),
    PRIMARY KEY (court_id, effective_from)
);

ALTER TABLE availability.slots
    ADD COLUMN generated_on date CHECK (isfinite(generated_on));

COMMENT ON COLUMN availability.slots.generated_on IS
    'Venue-local date of a generator-owned slot. A null value preserves existing inventory outside generator ownership.';

CREATE INDEX slots_generated_day_idx ON availability.slots (court_id, generated_on)
    WHERE generated_on IS NOT NULL AND status = 'ACTIVE';
