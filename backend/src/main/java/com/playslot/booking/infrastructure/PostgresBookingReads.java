package com.playslot.booking.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings.Booking;
import com.playslot.booking.application.port.in.ReadBookings.Cursor;
import com.playslot.booking.application.port.out.BookingReadStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresBookingReads implements BookingReadStore {

    private static final String BOOKING_PROJECTION = """
        SELECT b.id, b.court_id, b.sport_id, b.channel, b.status, b.starts_at, b.ends_at,
            h.expires_at, v.time_zone, b.total_paise, b.currency, b.created_at,
            ARRAY(SELECT i.slot_id FROM booking.booking_items i WHERE i.booking_id = b.id
                ORDER BY i.item_no) AS slot_ids
        FROM booking.bookings b
        JOIN catalog.courts c ON c.id = b.court_id
        JOIN catalog.venues v ON v.id = c.venue_id
        LEFT JOIN booking.slot_holds h ON h.booking_id = b.id
        """;

    private final JdbcTemplate jdbc;

    PostgresBookingReads(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Instant databaseTime() {
        return jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    @Override
    public List<Row> customerHistory(UUID customerId, Cursor cursor, Instant asOf, int limit) {
        return history("WHERE b.customer_user_id = ?", customerId, cursor, asOf, limit);
    }

    @Override
    public Optional<Booking> customerDetail(UUID customerId, UUID bookingId) {
        return detail("WHERE b.customer_user_id = ?", customerId, bookingId);
    }

    @Override
    public List<Row> venueHistory(UUID venueId, Cursor cursor, Instant asOf, int limit) {
        return history("WHERE c.venue_id = ?", venueId, cursor, asOf, limit);
    }

    @Override
    public Optional<Booking> venueDetail(UUID venueId, UUID bookingId) {
        return detail("WHERE c.venue_id = ?", venueId, bookingId);
    }

    private List<Row> history(String scope, UUID scopeId, Cursor cursor, Instant asOf, int limit) {
        String sql = BOOKING_PROJECTION + scope + " AND b.created_at <= ?";
        String order = " ORDER BY b.created_at DESC, b.id DESC LIMIT ?";
        if (cursor == null) {
            return jdbc.query(sql + order, PostgresBookingReads::row, scopeId, utc(asOf), limit);
        }
        return jdbc.query(sql + " AND (b.created_at, b.id) < (?, ?)" + order,
            PostgresBookingReads::row, scopeId, utc(asOf), utc(cursor.createdAt()), cursor.bookingId(), limit);
    }

    private Optional<Booking> detail(String scope, UUID scopeId, UUID bookingId) {
        return jdbc.query(BOOKING_PROJECTION + scope + " AND b.id = ?", PostgresBookingReads::row, scopeId, bookingId)
            .stream().map(Row::booking).findFirst();
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        var booking = new Booking(row.getObject("id", UUID.class), row.getObject("court_id", UUID.class),
            row.getObject("sport_id", UUID.class), List.of((UUID[]) row.getArray("slot_ids").getArray()),
            row.getString("channel"), row.getString("status"), instant(row, "starts_at"), instant(row, "ends_at"),
            instant(row, "expires_at"), row.getString("time_zone"), row.getLong("total_paise"), row.getString("currency"));
        return new Row(booking, instant(row, "created_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
