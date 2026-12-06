package com.playslot.administration.infrastructure;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.administration.application.port.in.ReadActivityReport.Court;
import com.playslot.administration.application.port.in.ReadActivityReport.Totals;
import com.playslot.administration.application.port.out.ActivityReportStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresActivityReport implements ActivityReportStore {
    private final JdbcTemplate jdbc;

    PostgresActivityReport(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Optional<ZoneId> venueZone(UUID venueId) {
        return jdbc.queryForList("SELECT time_zone FROM catalog.venues WHERE id = ?", String.class, venueId)
            .stream().findFirst().map(ZoneId::of);
    }

    @Override
    public List<Court> rows(UUID venueId, Instant from, Instant until, int limit) {
        var start = from.atOffset(ZoneOffset.UTC);
        var end = until.atOffset(ZoneOffset.UTC);
        return jdbc.query("""
            WITH courts AS MATERIALIZED (
                SELECT c.id, c.name, v.id AS venue_id, v.name AS venue_name
                FROM catalog.courts c JOIN catalog.venues v ON v.id = c.venue_id
                WHERE ?::uuid IS NULL OR c.venue_id = ?
                ORDER BY v.id, c.id LIMIT ?
            ), activity AS (
                SELECT b.court_id, count(*) AS bookings,
                    count(*) FILTER (WHERE b.status = 'PENDING_PAYMENT') AS pending,
                    count(*) FILTER (WHERE b.status = 'CONFIRMED') AS confirmed,
                    count(*) FILTER (WHERE b.status = 'COMPLETED') AS completed,
                    count(*) FILTER (WHERE b.status = 'CANCELLED') AS cancelled,
                    count(*) FILTER (WHERE b.status = 'EXPIRED') AS expired,
                    sum(b.total_paise) FILTER (WHERE b.status IN ('CONFIRMED','COMPLETED')) AS gross
                FROM courts c JOIN booking.bookings b ON b.court_id = c.id
                WHERE b.starts_at >= ? AND b.starts_at < ? GROUP BY b.court_id
            ), inventory AS (
                SELECT s.court_id, s.status, EXISTS (
                    SELECT 1 FROM booking.booking_items i JOIN booking.bookings b ON b.id = i.booking_id
                    WHERE i.slot_id = s.id AND b.status IN ('CONFIRMED','COMPLETED')
                ) AS booked, EXISTS (
                    SELECT 1 FROM booking.court_claims m WHERE m.court_id = s.court_id AND m.kind = 'MAINTENANCE'
                        AND m.released_at IS NULL AND m.starts_at < s.ends_at AND m.ends_at > s.starts_at
                ) OR EXISTS (
                    SELECT 1 FROM catalog.venue_closures m WHERE m.venue_id = c.venue_id
                        AND (m.court_id IS NULL OR m.court_id = c.id) AND m.cancelled_at IS NULL
                        AND m.starts_at < s.ends_at AND m.ends_at > s.starts_at
                ) AS closed
                FROM courts c JOIN availability.slots s ON s.court_id = c.id
                WHERE s.starts_at >= ? AND s.starts_at < ?
            ), occupancy AS (
                SELECT court_id, count(*) FILTER (WHERE booked) AS booked,
                    count(*) FILTER (WHERE booked OR (status = 'ACTIVE' AND NOT closed)) AS bookable
                FROM inventory GROUP BY court_id
            ), refunds AS (
                SELECT b.court_id, count(*) AS refunds, sum(r.amount_paise) AS refunded
                FROM payment.refunds r JOIN payment.payment_attempts a ON a.id = r.payment_attempt_id
                JOIN payment.payment_orders p ON p.id = a.order_id JOIN booking.bookings b ON b.id = p.booking_id
                JOIN courts c ON c.id = b.court_id
                WHERE r.status = 'SUCCEEDED' AND r.currency = 'INR' AND r.verified_at >= ? AND r.verified_at < ?
                GROUP BY b.court_id
            )
            SELECT c.venue_id, c.venue_name, c.id, c.name,
                coalesce(a.bookings, 0), coalesce(a.pending, 0), coalesce(a.confirmed, 0),
                coalesce(a.completed, 0), coalesce(a.cancelled, 0), coalesce(a.expired, 0),
                coalesce(o.booked, 0), coalesce(o.bookable, 0), coalesce(a.gross, 0),
                coalesce(r.refunds, 0), coalesce(r.refunded, 0)
            FROM courts c LEFT JOIN activity a ON a.court_id = c.id
            LEFT JOIN occupancy o ON o.court_id = c.id LEFT JOIN refunds r ON r.court_id = c.id
            ORDER BY c.venue_name, c.venue_id, c.name, c.id
            """, (row, index) -> new Court(row.getObject(1, UUID.class), row.getString(2),
                row.getObject(3, UUID.class), row.getString(4), new Totals(row.getLong(5), row.getLong(6),
                    row.getLong(7), row.getLong(8), row.getLong(9), row.getLong(10), row.getLong(11), row.getLong(12),
                    row.getBigDecimal(13).toBigIntegerExact().toString(), row.getLong(14),
                    row.getBigDecimal(15).toBigIntegerExact().toString())),
            venueId, venueId, limit, start, end, start, end, start, end);
    }
}
