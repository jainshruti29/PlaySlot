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
        for (String code : draft.amenities()) {
            if (jdbc.update("""
                INSERT INTO catalog.venue_amenities (venue_id, amenity_code, created_at)
                SELECT ?, code, now() FROM catalog.amenities WHERE code = ? AND active
                """, id, code) != 1) {
                throw new IllegalArgumentException("Unknown or inactive venue amenity.");
            }
        }
        return find(id, false).orElseThrow();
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
}
