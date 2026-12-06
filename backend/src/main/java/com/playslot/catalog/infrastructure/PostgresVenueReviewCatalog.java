package com.playslot.catalog.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.catalog.application.port.in.VenueReviewCatalog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresVenueReviewCatalog implements VenueReviewCatalog {

    private static final String COURTS = """
        SELECT id, venue_id, name, status, version, resource_type, surface, capacity, indoor,
            ARRAY(SELECT sport_id FROM catalog.court_sports WHERE court_id = c.id AND enabled ORDER BY sport_id)
        FROM catalog.courts c
        """;
    private static final RowMapper<Court> COURT = (row, index) -> new Court(row.getObject(1, UUID.class),
        row.getObject(2, UUID.class), row.getString(3), List.of((UUID[]) row.getArray(10).getArray()),
        row.getString(4), row.getLong(5), row.getString(6), row.getString(7), row.getObject(8, Integer.class),
        row.getObject(9, Boolean.class));

    private final JdbcTemplate jdbc;
    private static final RowMapper<Photo> PHOTO = (row, index) ->
        new Photo(row.getObject(1, UUID.class), row.getString(2), row.getString(3));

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
            photos(id), row.getString(12), row.getString(13), row.getLong(14)), id).stream().findFirst();
    }

    @Override
    public Venue transition(UUID id, String state, boolean submitted) {
        jdbc.update("""
            UPDATE catalog.venues SET approval_state = ?, version = version + 1,
                publication_state = CASE WHEN ? = 'SUSPENDED' AND publication_state = 'PUBLISHED'
                    THEN 'WITHDRAWN' ELSE publication_state END,
                submitted_version = CASE WHEN ? THEN version + 1 ELSE submitted_version END,
                updated_at = greatest(updated_at, now()) WHERE id = ?
            """, state, state, submitted, id);
        return find(id, false).orElseThrow();
    }

    @Override
    public List<Summary> summaries(List<UUID> venueIds) {
        if (venueIds.isEmpty()) return List.of();
        String ids = venueIds.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",", "{", "}"));
        return jdbc.query("""
            SELECT id, name, publication_state, approval_state FROM catalog.venues
            WHERE id = ANY(CAST(? AS uuid[])) ORDER BY name, id
            """, (row, index) -> new Summary(row.getObject(1, UUID.class), row.getString(2), row.getString(3),
                row.getString(4)), ids);
    }

    @Override
    public Options options() {
        return new Options(jdbc.query("SELECT id, name FROM catalog.sports WHERE enabled ORDER BY name, id",
            (row, index) -> new SportOption(row.getObject(1, UUID.class), row.getString(2))),
            jdbc.queryForList("SELECT code FROM catalog.amenities WHERE active ORDER BY code", String.class));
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
    public Court createCourt(UUID id, UUID venueId, CourtDetails details) {
        jdbc.update("""
            INSERT INTO catalog.courts (id, venue_id, name, status, resource_type, surface, capacity, indoor, created_at, updated_at)
            VALUES (?, ?, ?, coalesce(?, 'ACTIVE'), coalesce(?, 'COURT'), ?, ?, ?, now(), now())
            """, id, venueId, details.name(), details.status(), details.resourceType(), details.surface(), details.capacity(),
            details.indoor());
        replaceCourtSports(id, details.sportIds());
        return court(venueId, id).orElseThrow();
    }

    @Override
    public List<Court> courts(UUID venueId) {
        return jdbc.query(COURTS + " WHERE venue_id = ? ORDER BY name, id", COURT, venueId);
    }

    @Override
    public List<PublicCourt> publicCourts(UUID venueId) {
        return jdbc.query("""
            SELECT c.id, c.name, c.resource_type, c.surface, c.capacity, c.indoor,
                   array_agg(s.name ORDER BY s.name, s.id) AS sports
            FROM catalog.venues v
            JOIN catalog.courts c ON c.venue_id = v.id AND c.status = 'ACTIVE'
            JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
            JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
            WHERE v.id = ? AND v.publication_state = 'PUBLISHED' AND v.approval_state = 'APPROVED'
            GROUP BY c.id
            ORDER BY c.name, c.id
            """, (rs, row) -> new PublicCourt(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("resource_type"), rs.getString("surface"), rs.getObject("capacity", Integer.class),
                rs.getObject("indoor", Boolean.class), List.of((String[]) rs.getArray("sports").getArray())), venueId);
    }

    @Override
    public Optional<Court> court(UUID venueId, UUID courtId) {
        return jdbc.query(COURTS + " WHERE venue_id = ? AND id = ?", COURT, venueId, courtId).stream().findFirst();
    }

    @Override
    public Court editCourt(UUID venueId, UUID courtId, CourtDetails details) {
        jdbc.update("""
            UPDATE catalog.courts SET name = coalesce(?, name), status = coalesce(?, status),
                resource_type = coalesce(?, resource_type), surface = coalesce(?, surface),
                capacity = coalesce(?, capacity), indoor = coalesce(?, indoor), version = version + 1,
                updated_at = greatest(now(), updated_at) WHERE venue_id = ? AND id = ?
            """, details.name(), details.status(), details.resourceType(), details.surface(), details.capacity(),
            details.indoor(), venueId, courtId);
        if (details.sportIds() != null) {
            replaceCourtSports(courtId, details.sportIds());
        }
        return court(venueId, courtId).orElseThrow();
    }

    private void replaceCourtSports(UUID id, List<UUID> sportIds) {
        jdbc.update("UPDATE catalog.court_sports SET enabled = false WHERE court_id = ? AND enabled", id);
        for (UUID sportId : sportIds) {
            if (jdbc.update("""
                INSERT INTO catalog.court_sports (court_id, sport_id)
                SELECT ?, sport.id FROM catalog.sports sport WHERE sport.id = ? AND sport.enabled
                ON CONFLICT (court_id, sport_id) DO UPDATE SET enabled = true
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

    private List<Photo> photos(UUID venueId) {
        return jdbc.query("""
            SELECT id, alt_text, content_type FROM catalog.venue_media WHERE venue_id = ?
                AND status = 'READY' AND position IS NOT NULL AND content_type IS NOT NULL ORDER BY position
            """, PHOTO, venueId);
    }

    @Override
    public Optional<Photo> photo(UUID venueId, UUID mediaId) {
        return jdbc.query("""
            SELECT id, alt_text, content_type FROM catalog.venue_media WHERE venue_id = ? AND id = ?
                AND status = 'READY' AND position IS NOT NULL AND content_type IS NOT NULL
            """, PHOTO, venueId, mediaId).stream().findFirst();
    }

    @Override
    public Optional<Photo> attachPhoto(UUID venueId, UUID mediaId, String altText, String contentType) {
        var attached = jdbc.query("""
            INSERT INTO catalog.venue_media (id, venue_id, storage_key, status, alt_text, position, content_type,
                created_at, updated_at)
            SELECT ?, ?, ?, 'READY', ?, position, ?, now(), now()
            FROM generate_series(0, 11) AS positions(position)
            WHERE NOT EXISTS (
                SELECT 1 FROM catalog.venue_media media WHERE media.venue_id = ? AND media.position = positions.position
            )
            ORDER BY position LIMIT 1
            RETURNING id, alt_text, content_type
            """, PHOTO, mediaId, venueId, mediaId.toString(), altText, contentType, venueId).stream().findFirst();
        if (attached.isPresent()) {
            jdbc.update("""
                UPDATE catalog.venues SET version = version + 1, submitted_version = NULL,
                    approval_state = CASE WHEN approval_state = 'APPROVED' THEN 'NOT_SUBMITTED' ELSE approval_state END,
                    updated_at = greatest(updated_at, now()) WHERE id = ?
                """, venueId);
        }
        return attached;
    }
}
