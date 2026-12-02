package com.playslot.search.infrastructure;

import java.util.UUID;

import com.playslot.search.application.port.in.NearbyVenues;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresNearbyVenues implements NearbyVenues {

    private static final String FIND = """
        WITH request AS (
            SELECT public.ST_SetSRID(public.ST_MakePoint(?, ?), 4326)::public.geography AS origin,
                   CAST(? AS uuid) AS sport_id
        ), nearby AS (
            SELECT v.id, v.name, public.ST_Distance(v.location, r.origin, true) AS distance_m
            FROM catalog.venues v
            CROSS JOIN request r
            WHERE v.publication_state = 'PUBLISHED' AND v.approval_state = 'APPROVED'
              AND public.ST_DWithin(v.location, r.origin, ?, true)
              AND EXISTS (
                  SELECT 1
                  FROM catalog.courts c
                  JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
                  JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
                  WHERE c.venue_id = v.id AND c.status = 'ACTIVE'
                    AND (r.sport_id IS NULL OR s.id = r.sport_id)
              )
        ), ranked AS (
            SELECT id, name, round(distance_m)::bigint AS distance_m,
                   round(distance_m * 1000)::bigint AS distance_mm
            FROM nearby
        )
        SELECT id, name, distance_m, distance_mm
        FROM ranked
        WHERE (distance_mm, id) > (?, CAST(? AS uuid))
        ORDER BY distance_mm, id
        LIMIT ?
        """;

    private final JdbcTemplate jdbc;

    PostgresNearbyVenues(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Page find(Query query) {
        Position after = query.after();
        long afterDistance = after == null ? -1 : after.distanceMillimeters();
        UUID afterVenue = after == null ? null : after.venueId();
        var rows = jdbc.query(FIND, (rs, row) -> {
            UUID id = rs.getObject("id", UUID.class);
            return new Match(new Venue(id, rs.getString("name"), rs.getLong("distance_m")),
                new Position(rs.getLong("distance_mm"), id));
        }, query.longitude(), query.latitude(), query.sportId(), query.radiusMeters(),
            afterDistance, afterVenue, query.limit() + 1);
        var items = rows.stream().limit(query.limit()).map(Match::venue).toList();
        Position next = rows.size() > query.limit() ? rows.get(query.limit() - 1).position() : null;
        return new Page(items, next);
    }

    private record Match(Venue venue, Position position) {}
}
