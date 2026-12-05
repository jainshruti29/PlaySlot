package com.playslot.booking.infrastructure;

import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.ConfirmBookingCapture;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.booking.application.port.out.ReservationStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
@Transactional(propagation = Propagation.MANDATORY)
class PostgresBookingCapture implements ConfirmBookingCapture {

    private final JdbcTemplate jdbc;
    private final CourtInventoryGates gates;
    private final ReservationStore reservations;

    PostgresBookingCapture(JdbcTemplate jdbc, CourtInventoryGates gates, ReservationStore reservations) {
        this.jdbc = jdbc;
        this.gates = gates;
        this.reservations = reservations;
    }

    @Override
    public void lock(UUID bookingId) {
        UUID court = jdbc.queryForObject("SELECT court_id FROM booking.bookings WHERE id = ?", UUID.class, bookingId);
        gates.lock(List.of(court));
    }

    @Override
    public Outcome apply(UUID bookingId, UUID attemptId, long amountPaise, String currency) {
        lock(bookingId);
        var state = jdbc.queryForObject("""
            SELECT b.channel, b.total_paise, b.currency, a.payment_attempt_id
            FROM booking.bookings b
            LEFT JOIN booking.capture_applications a ON a.booking_id = b.id
            WHERE b.id = ?
            """, (row, index) -> new State(row.getString(1), row.getLong(2), row.getString(3),
                row.getObject(4, UUID.class)), bookingId);
        if (!"CUSTOMER".equals(state.channel()) || state.total() != amountPaise || !state.currency().equals(currency)) {
            return Outcome.AMOUNT_MISMATCH;
        }
        if (state.applied() != null) {
            return state.applied().equals(attemptId) ? Outcome.REPLAY : Outcome.EXTRA_CAPTURE;
        }

        int changed = jdbc.update("""
            UPDATE booking.bookings b SET status = 'CONFIRMED', confirmed_at = statement_timestamp(),
                updated_at = statement_timestamp()
            FROM booking.slot_holds h, booking.court_claims c
            WHERE b.id = ? AND b.status = 'PENDING_PAYMENT'
              AND h.booking_id = b.id AND c.id = h.claim_id AND c.booking_id = b.id
              AND c.kind = 'HELD' AND c.released_at IS NULL AND c.hold_expires_at = h.expires_at
              AND c.starts_at = b.starts_at AND c.ends_at = b.ends_at
              AND clock_timestamp() < h.expires_at
            """, bookingId);
        if (changed == 0) {
            reservations.expireLockedHold(bookingId, reservations.databaseTime());
            return Outcome.HOLD_UNAVAILABLE;
        }
        int claimChanged = jdbc.update("""
            UPDATE booking.court_claims SET kind = 'BOOKED', hold_expires_at = NULL
            WHERE booking_id = ? AND kind = 'HELD' AND released_at IS NULL
            """, bookingId);
        if (claimChanged != 1) throw new IllegalStateException("Confirmed booking lost its claim");

        jdbc.update("INSERT INTO booking.capture_applications (booking_id, payment_attempt_id) VALUES (?, ?)",
            bookingId, attemptId);
        jdbc.update("""
            INSERT INTO booking.outbox_events (id, booking_id, event_type, occurred_at)
            VALUES (?, ?, 'BOOKING_CONFIRMED', clock_timestamp())
            """, UUID.randomUUID(), bookingId);
        return Outcome.APPLIED;
    }

    private record State(String channel, long total, String currency, UUID applied) {}
}
