package com.playslot.search.infrastructure;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.playslot.search.application.port.in.NearbyVenues;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PostgresNearbyVenues implements NearbyVenues {

    private static final String FIND_DISTANCE = """
        WITH request AS (
            SELECT public.ST_SetSRID(public.ST_MakePoint(:lon, :lat), 4326)::public.geography AS origin
        ), candidates AS MATERIALIZED (
            SELECT v.id, public.ST_Distance(v.location, r.origin, true) AS distance_m
            FROM catalog.venues v CROSS JOIN request r
            WHERE v.publication_state = 'PUBLISHED' AND v.approval_state = 'APPROVED'
              AND public.ST_DWithin(v.location, r.origin, :coarseRadius, false)
              AND EXISTS (
                  SELECT 1 FROM catalog.courts c
                  JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
                  JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
                  WHERE c.venue_id = v.id AND c.status = 'ACTIVE'
                    AND (CAST(:sport AS uuid) IS NULL OR s.id = CAST(:sport AS uuid))
                    AND (CAST(:courtType AS text) IS NULL OR c.resource_type = CAST(:courtType AS text))
              )
              AND NOT EXISTS (
                  SELECT 1 FROM unnest(string_to_array(:amenities, ',')) AS required(code)
                  WHERE NOT EXISTS (
                      SELECT 1 FROM catalog.venue_amenities va
                      JOIN catalog.amenities a ON a.code = va.amenity_code AND a.active
                      WHERE va.venue_id = v.id AND a.code = required.code
                  )
              )
        ), page AS MATERIALIZED (
            SELECT *, round(distance_m * 1000)::bigint AS distance_mm
            FROM candidates
            WHERE distance_m <= :radius
              AND (CAST(:afterVenue AS uuid) IS NULL
                OR (round(distance_m * 1000)::bigint, id) > (:afterDistance, CAST(:afterVenue AS uuid)))
            ORDER BY distance_mm, id
            LIMIT :limit
        )
        SELECT p.id, v.name, round(p.distance_m)::bigint AS distance_m, p.distance_mm,
               0 AS price_missing, 0::bigint AS sort_price, offer.price_paise,
               public.ST_Y(v.location::public.geometry) AS latitude,
               public.ST_X(v.location::public.geometry) AS longitude
        FROM page p
        JOIN catalog.venues v ON v.id = p.id
        CROSS JOIN LATERAL (
            SELECT min(o.price_paise) AS price_paise
            FROM catalog.courts c
            JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
            JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
            JOIN search.indicative_offers o ON o.court_id = c.id AND o.sport_id = s.id
            WHERE c.venue_id = p.id AND c.status = 'ACTIVE'
              AND (CAST(:sport AS uuid) IS NULL OR s.id = CAST(:sport AS uuid))
              AND (CAST(:courtType AS text) IS NULL OR c.resource_type = CAST(:courtType AS text))
              AND o.starts_at BETWEEN CAST(:anchor AS timestamptz) AND CAST(:anchor AS timestamptz) + interval '167 hours'
              AND o.fresh_until > CAST(:readAt AS timestamptz)
        ) offer
        ORDER BY p.distance_mm, p.id
        """;

    private static final String FIND = """
        WITH request AS (
            SELECT public.ST_SetSRID(public.ST_MakePoint(:lon, :lat), 4326)::public.geography AS origin,
                   CAST(:sport AS uuid) AS sport_id, CAST(:courtType AS text) AS court_type,
                   CAST(:anchor AS timestamptz) AS anchor, CAST(:minPrice AS bigint) AS min_price,
                   CAST(:maxPrice AS bigint) AS max_price
        ), nearby AS (
            SELECT v.id, v.name, public.ST_Distance(v.location, r.origin, true) AS distance_m,
                   eligible.price_paise, v.location
            FROM catalog.venues v
            CROSS JOIN request r
            JOIN LATERAL (
                  SELECT min(o.price_paise) AS price_paise
                  FROM catalog.courts c
                  JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
                  JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
                  LEFT JOIN search.indicative_offers o ON o.court_id = c.id AND o.sport_id = s.id
                      AND o.starts_at >= r.anchor
                      AND o.starts_at <= r.anchor + interval '167 hours'
                      AND o.fresh_until > CAST(:readAt AS timestamptz)
                  WHERE c.venue_id = v.id AND c.status = 'ACTIVE'
                    AND (r.sport_id IS NULL OR s.id = r.sport_id)
                    AND (r.court_type IS NULL OR c.resource_type = r.court_type)
                  HAVING count(*) > 0
            ) eligible ON true
            WHERE v.publication_state = 'PUBLISHED' AND v.approval_state = 'APPROVED'
              AND public.ST_DWithin(v.location, r.origin, :radius, true)
              AND (r.min_price IS NULL OR eligible.price_paise >= r.min_price)
              AND (r.max_price IS NULL OR eligible.price_paise <= r.max_price)
              AND NOT EXISTS (
                  SELECT 1 FROM unnest(string_to_array(:amenities, ',')) AS required(code)
                  WHERE NOT EXISTS (
                      SELECT 1 FROM catalog.venue_amenities va
                      JOIN catalog.amenities a ON a.code = va.amenity_code AND a.active
                      WHERE va.venue_id = v.id AND a.code = required.code
                  )
              )
        ), ranked AS (
            SELECT id, name, location, price_paise, round(distance_m)::bigint AS distance_m,
                   round(distance_m * 1000)::bigint AS distance_mm,
                   CASE WHEN :priceOrder <> 0 AND price_paise IS NULL THEN 1 ELSE 0 END AS price_missing,
                   coalesce(price_paise * :priceOrder, 0) AS sort_price
            FROM nearby
        )
        SELECT id, name, price_paise, distance_m, distance_mm, price_missing, sort_price,
               public.ST_Y(location::public.geometry) AS latitude,
               public.ST_X(location::public.geometry) AS longitude
        FROM ranked
        WHERE (price_missing, sort_price, distance_mm, id)
              > (:afterMissing, :afterPrice, :afterDistance, CAST(:afterVenue AS uuid))
        ORDER BY price_missing, sort_price, distance_mm, id
        LIMIT :limit
        """;

    private final JdbcClient jdbc;
    private final Clock clock;

    PostgresNearbyVenues(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Page find(Query query) {
        Position after = query.after();
        Instant readAt = clock.instant();
        Instant anchor = after == null ? readAt : after.anchor();
        int priceOrder = switch (query.sort()) {
            case DISTANCE_ASC -> 0;
            case PRICE_ASC -> 1;
            case PRICE_DESC -> -1;
        };
        boolean distanceOnly = priceOrder == 0 && query.minPricePaise() == null && query.maxPricePaise() == null;
        List<Match> rows;
        if (distanceOnly && after == null && query.radiusMeters() >= 5_000) {
            int innerRadius = Math.min(5_000, query.radiusMeters() * 3 / 10);
            rows = read(query, after, readAt, anchor, priceOrder, FIND_DISTANCE, innerRadius);
            // An extra row strictly inside the rounded boundary proves that the outer ring cannot change this page.
            if (rows.size() > query.limit()
                && rows.getLast().position().distanceMillimeters() < innerRadius * 1_000L) {
                return page(rows, query.limit());
            }
        }
        rows = read(query, after, readAt, anchor, priceOrder, distanceOnly ? FIND_DISTANCE : FIND,
            query.radiusMeters());
        return page(rows, query.limit());
    }

    private List<Match> read(Query query, Position after, Instant readAt, Instant anchor,
                             int priceOrder, String sql, int radius) {
        return jdbc.sql(sql)
            .param("lon", query.longitude())
            .param("lat", query.latitude())
            .param("sport", query.sportId())
            .param("courtType", query.courtType() == null ? null : query.courtType().name())
            .param("anchor", anchor.atOffset(ZoneOffset.UTC))
            .param("readAt", readAt.atOffset(ZoneOffset.UTC))
            .param("minPrice", query.minPricePaise())
            .param("maxPrice", query.maxPricePaise())
            .param("radius", radius)
            // WGS84 spherical distances can exceed spheroidal distances by less than 1%.
            // The wider indexed check only selects candidates. Exact distance still governs inclusion and ordering.
            .param("coarseRadius", radius * 1.01)
            .param("amenities", String.join(",", query.amenities()))
            .param("priceOrder", priceOrder)
            .param("afterMissing", after == null ? -1 : after.priceMissing())
            .param("afterPrice", after == null ? 0 : after.sortPrice())
            .param("afterDistance", after == null ? 0 : after.distanceMillimeters())
            .param("afterVenue", after == null ? null : after.venueId())
            .param("limit", query.limit() + 1)
            .query((rs, row) -> {
                UUID id = rs.getObject("id", UUID.class);
                var venue = new Venue(id, rs.getString("name"), rs.getLong("distance_m"),
                    rs.getObject("price_paise", Long.class), rs.getDouble("latitude"), rs.getDouble("longitude"));
                return new Match(venue, new Position(rs.getInt("price_missing"), rs.getLong("sort_price"),
                    rs.getLong("distance_mm"), id, anchor));
            }).list();
    }

    private static Page page(List<Match> rows, int limit) {
        var items = rows.stream().limit(limit).map(Match::venue).toList();
        Position next = rows.size() > limit ? rows.get(limit - 1).position() : null;
        return new Page(items, next);
    }

    private record Match(Venue venue, Position position) {}

    @Override
    public Long indicativePrice(UUID venueId) {
        return jdbc.sql("""
            SELECT min(o.price_paise) AS price
            FROM catalog.venues v
            JOIN catalog.courts c ON c.venue_id = v.id AND c.status = 'ACTIVE'
            JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
            JOIN catalog.sports s ON s.id = cs.sport_id AND s.enabled
            JOIN search.indicative_offers o ON o.court_id = c.id AND o.sport_id = s.id
            WHERE v.id = :venueId AND v.publication_state = 'PUBLISHED' AND v.approval_state = 'APPROVED'
              AND o.starts_at BETWEEN :now AND CAST(:now AS timestamptz) + interval '167 hours'
              AND o.fresh_until > :now
            HAVING count(*) > 0
            """)
            .param("venueId", venueId)
            .param("now", clock.instant().atOffset(ZoneOffset.UTC))
            .query((rs, row) -> rs.getObject("price", Long.class))
            .optional().orElse(null);
    }
}
