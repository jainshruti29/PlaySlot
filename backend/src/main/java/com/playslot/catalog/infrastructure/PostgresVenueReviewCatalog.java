package com.playslot.catalog.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.catalog.application.port.in.VenueReviewCatalog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresVenueReviewCatalog implements VenueReviewCatalog {

    private final JdbcTemplate jdbc;

    PostgresVenueReviewCatalog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Venue create(UUID id, Draft draft) {
        var address = draft.address();
        jdbc.update("""
            INSERT INTO catalog.venues (id, name, address_line_1, address_line_2, locality, region, postal_code,
                country_code, location, time_zone, publication_state, approval_state, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, public.ST_SetSRID(public.ST_MakePoint(?, ?), 4326)::public.geography,
                ?, 'DRAFT', 'NOT_SUBMITTED', now(), now())
            """, id, draft.name(), address.line1(), address.line2(), address.locality(), address.region(),
            address.postalCode(), address.countryCode(), draft.longitude(), draft.latitude(), draft.venueTimeZone());
        replaceAmenities(id, draft.amenities());
        return find(id, false).orElseThrow();
    }

    private void replaceAmenities(UUID id, List<String> amenities) {
        jdbc.update("DELETE FROM catalog.venue_amenities WHERE venue_id = ?", id);
        for (String code : amenities) {
            if (jdbc.update("""
                INSERT INTO catalog.venue_amenities (venue_id, amenity_code, created_at)
                SELECT ?, code, now() FROM catalog.amenities WHERE code = ? AND active
                """, id, code) != 1) {
                throw new IllegalArgumentException("Unknown or inactive venue amenity.");
            }
        }
    }

    @Override
    public Optional<Venue> find(UUID id, boolean lock) {
        String query = """
            SELECT id, name, address_line_1, address_line_2, locality, region, postal_code, country_code,
                public.ST_Y(location::public.geometry), public.ST_X(location::public.geometry),
                time_zone, publication_state, approval_state, version,
                ARRAY(SELECT amenity_code FROM catalog.venue_amenities WHERE venue_id = v.id ORDER BY amenity_code)
            FROM catalog.venues v WHERE id = ?
            """;
        return jdbc.query(query + (lock ? " FOR UPDATE" : ""), (row, index) -> new Venue(
            row.getObject(1, UUID.class), row.getString(2),
            new Address(row.getString(3), row.getString(4), row.getString(5), row.getString(6), row.getString(7),
                row.getString(8)),
            row.getDouble(9), row.getDouble(10), row.getString(11), List.of((String[]) row.getArray(15).getArray()),
            List.of(), row.getString(12), row.getString(13), row.getLong(14)), id).stream().findFirst();
    }

    @Override
    public Venue transition(UUID id, String state, boolean submitted) {
        jdbc.update("""
            UPDATE catalog.venues SET approval_state = ?, version = version + 1,
                submitted_version = CASE WHEN ? THEN version + 1 ELSE submitted_version END,
                updated_at = greatest(updated_at, now()) WHERE id = ?
            """, state, submitted, id);
        return find(id, false).orElseThrow();
    }

    @Override
    public Venue edit(UUID id, Edit edit) {
        jdbc.update("""
            UPDATE catalog.venues SET name = coalesce(?, name), version = version + 1,
                approval_state = CASE WHEN approval_state = 'APPROVED' THEN 'NOT_SUBMITTED' ELSE approval_state END,
                submitted_version = NULL, updated_at = greatest(updated_at, now()) WHERE id = ?
            """, edit.name(), id);
        if (edit.address() != null) {
            var address = edit.address();
            jdbc.update("""
                UPDATE catalog.venues SET address_line_1 = ?, address_line_2 = ?, locality = ?,
                    region = ?, postal_code = ?, country_code = ? WHERE id = ?
                """, address.line1(), address.line2(), address.locality(), address.region(), address.postalCode(),
                address.countryCode(), id);
        }
        if (edit.latitude() != null) {
            jdbc.update("""
                UPDATE catalog.venues SET location = public.ST_SetSRID(public.ST_MakePoint(?, ?), 4326)::public.geography
                WHERE id = ?
                """, edit.longitude(), edit.latitude(), id);
        }
        if (edit.amenities() != null) {
            replaceAmenities(id, edit.amenities());
        }
        return find(id, false).orElseThrow();
    }

    @Override
    public Venue setPublication(UUID id, String state) {
        jdbc.update("""
            UPDATE catalog.venues SET publication_state = ?, version = version + 1,
                updated_at = greatest(updated_at, now()) WHERE id = ?
            """, state, id);
        return find(id, false).orElseThrow();
    }

    @Override
    public void createCourt(UUID id, UUID venueId, String name, List<UUID> sportIds) {
        jdbc.update("""
            INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', now(), now())
            """, id, venueId, name);
        for (UUID sportId : sportIds) {
            if (jdbc.update("""
                INSERT INTO catalog.court_sports (court_id, sport_id)
                SELECT ?, sport.id FROM catalog.sports sport WHERE sport.id = ? AND sport.enabled
                """, id, sportId) != 1) {
                throw new IllegalArgumentException("Use enabled sport IDs.");
            }
        }
    }

    @Override
    public List<UUID> courtIds(UUID venueId) {
        return jdbc.queryForList("SELECT id FROM catalog.courts WHERE venue_id = ? ORDER BY id", UUID.class, venueId);
    }

    @Override
    public boolean hasEligibleCourt(UUID venueId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM catalog.courts court
                JOIN catalog.court_sports offering ON offering.court_id = court.id
                JOIN catalog.sports sport ON sport.id = offering.sport_id
                WHERE court.venue_id = ? AND court.status = 'ACTIVE' AND offering.enabled AND sport.enabled
            )
            """, Boolean.class, venueId));
    }
}
