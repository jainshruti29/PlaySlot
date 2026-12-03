CREATE INDEX courts_active_venue_type_idx
    ON catalog.courts (venue_id, resource_type, id)
    WHERE status = 'ACTIVE';
