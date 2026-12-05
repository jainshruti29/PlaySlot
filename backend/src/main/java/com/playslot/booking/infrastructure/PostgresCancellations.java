package com.playslot.booking.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.CancelBooking.Reason;
import com.playslot.booking.application.port.in.CancelBooking.Result;
import com.playslot.booking.application.port.out.CancellationStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresCancellations implements CancellationStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    PostgresCancellations(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<Target> find(UUID bookingId) {
        return jdbc.query("""
            SELECT b.id, b.customer_user_id, c.venue_id, b.court_id, b.channel, b.status, b.starts_at, h.expires_at,
                (b.cancellation_policy_snapshot->>'customerCutoffHours')::integer AS cutoff_hours,
                (b.cancellation_policy_snapshot->>'customerCancellationAllowed')::boolean AS customer_allowed,
                coalesce((b.cancellation_policy_snapshot->>'refundBasisPoints')::integer, 10000) AS refund_basis_points
            FROM booking.bookings b
            JOIN catalog.courts c ON c.id = b.court_id
            LEFT JOIN booking.slot_holds h ON h.booking_id = b.id
            WHERE b.id = ?
            """, (row, index) -> new Target(row.getObject("id", UUID.class), row.getObject("customer_user_id", UUID.class),
                row.getObject("venue_id", UUID.class), row.getObject("court_id", UUID.class),
                row.getString("channel"), row.getString("status"), instant(row, "starts_at"), instant(row, "expires_at"),
                row.getObject("cutoff_hours", Integer.class), row.getObject("customer_allowed", Boolean.class),
                row.getInt("refund_basis_points")),
            bookingId).stream().findFirst();
    }

    @Override
    public Optional<Receipt> receipt(UUID actorId, UUID bookingId, String key) {
        return jdbc.query("""
            SELECT request_hash, response_body FROM booking.idempotency_records
            WHERE actor_id = ? AND operation = 'CANCEL' AND target_id = ? AND operation_key = ?
            """, (row, index) -> new Receipt(row.getBytes(1), json.readValue(row.getString(2), Result.class)),
            actorId, bookingId, key).stream().findFirst();
    }

    @Override
    public void cancel(Target target, UUID actorId, boolean customer, Reason reason, Instant now,
                       Instant customerCutoff, boolean refundRequired) {
        UUID id = target.id();
        var timestamp = utc(now);
        int released = jdbc.update("""
            UPDATE booking.court_claims SET released_at = ?
            WHERE booking_id = ? AND released_at IS NULL AND kind IN ('HELD', 'BOOKED')
            """, timestamp, id);
        int changed = jdbc.update("""
            UPDATE booking.bookings
            SET status = 'CANCELLED', updated_at = ?, cancelled_at = ?, cancelled_by = ?, cancellation_reason = ?
            WHERE id = ? AND status = ?
            """, timestamp, timestamp, actorId, reason.name(), id, target.status());
        if (released != 1 || changed != 1) {
            throw new IllegalStateException("Booking cancellation could not release its active claim");
        }

        jdbc.update("""
            INSERT INTO booking.cancellation_audit (booking_id, actor_id, actor_scope, previous_status,
                reason, cancelled_at, customer_cutoff_at, refund_required)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """, id, actorId, customer ? "CUSTOMER" : "VENUE", target.status(), reason.name(), timestamp,
            customerCutoff == null ? null : utc(customerCutoff), refundRequired);

        recordEvent(id, "BOOKING_CANCELLED", timestamp);
        if (refundRequired) {
            recordEvent(id, "REFUND_REQUIRED", timestamp);
        }
    }

    @Override
    public void saveReceipt(UUID actorId, UUID bookingId, String key, byte[] fingerprint, Result result) {
        jdbc.update("""
            INSERT INTO booking.idempotency_records (actor_id, operation, target_id, operation_key,
                request_hash, booking_id, response_status, response_body)
            VALUES (?, 'CANCEL', ?, ?, ?, ?, 201, CAST(? AS jsonb))
            """, actorId, bookingId, key, fingerprint, bookingId, json.writeValueAsString(result));
    }

    private void recordEvent(UUID bookingId, String type, OffsetDateTime now) {
        jdbc.update("""
            INSERT INTO booking.outbox_events (id, booking_id, event_type, occurred_at)
            VALUES (?, ?, ?, ?)
            """, UUID.randomUUID(), bookingId, type, now);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
