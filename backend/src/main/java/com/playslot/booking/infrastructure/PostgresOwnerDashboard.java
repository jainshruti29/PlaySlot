package com.playslot.booking.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadOwnerDashboard.Court;
import com.playslot.booking.application.port.in.ReadOwnerDashboard.Reservation;
import com.playslot.booking.application.port.out.OwnerDashboardStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresOwnerDashboard implements OwnerDashboardStore {
    private final JdbcTemplate jdbc;

    PostgresOwnerDashboard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ZoneId> timeZone(UUID venueId) {
        return jdbc.queryForList("SELECT time_zone FROM catalog.venues WHERE id = ?", String.class, venueId)
            .stream().findFirst().map(ZoneId::of);
    }

    @Override
    public List<Court> courts(UUID venueId, Instant from, Instant until) {
        return jdbc.query("""
            WITH venue_courts AS (
                SELECT id, name FROM catalog.courts WHERE venue_id = ?
            ), booking_totals AS (
                SELECT b.court_id, count(*) AS reservations, sum(b.total_paise) AS gross
                FROM venue_courts c JOIN booking.bookings b ON b.court_id = c.id
                WHERE b.starts_at >= ? AND b.starts_at < ? AND b.status IN ('CONFIRMED', 'COMPLETED')
                GROUP BY b.court_id
            ), inventory AS (
                SELECT s.court_id, s.status, EXISTS (
                    SELECT 1 FROM booking.booking_items i JOIN booking.bookings b ON b.id = i.booking_id
                    WHERE i.slot_id = s.id AND b.status IN ('CONFIRMED', 'COMPLETED')
                ) AS booked, EXISTS (
                    SELECT 1 FROM booking.court_claims m WHERE m.court_id = s.court_id
                        AND m.kind = 'MAINTENANCE' AND m.released_at IS NULL
                        AND m.starts_at < s.ends_at AND m.ends_at > s.starts_at
                ) AS closed
                FROM venue_courts c JOIN availability.slots s ON s.court_id = c.id
                WHERE s.starts_at >= ? AND s.starts_at < ?
            ), usage AS (
                SELECT court_id, count(*) FILTER (WHERE booked) AS booked,
                    count(*) FILTER (WHERE booked OR (status = 'ACTIVE' AND NOT closed)) AS bookable
                FROM inventory GROUP BY court_id
            )
            SELECT c.id, c.name, coalesce(b.reservations, 0), coalesce(u.booked, 0),
                coalesce(u.bookable, 0), coalesce(b.gross, 0)
            FROM venue_courts c LEFT JOIN booking_totals b ON b.court_id = c.id
            LEFT JOIN usage u ON u.court_id = c.id ORDER BY c.name, c.id
            """, (row, index) -> new Court(row.getObject(1, UUID.class), row.getString(2), row.getLong(3),
                row.getLong(4), row.getLong(5), row.getBigDecimal(6).toBigIntegerExact().toString()),
            venueId, utc(from), utc(until), utc(from), utc(until));
    }

    @Override
    public List<Reservation> upcoming(UUID venueId, Instant now, Instant until) {
        return jdbc.query("""
            SELECT b.id, c.name, b.starts_at, b.ends_at, b.channel
            FROM catalog.courts c JOIN booking.bookings b ON b.court_id = c.id
            WHERE c.venue_id = ? AND b.status = 'CONFIRMED' AND b.starts_at >= ? AND b.starts_at < ?
            ORDER BY b.starts_at, b.id LIMIT 20
            """, (row, index) -> new Reservation(row.getObject(1, UUID.class), row.getString(2),
                row.getObject(3, OffsetDateTime.class).toInstant(), row.getObject(4, OffsetDateTime.class).toInstant(),
                row.getString(5)), venueId, utc(now), utc(until));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
