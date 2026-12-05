package com.playslot.booking.infrastructure;

import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.FindActiveHold.ActiveHold;
import com.playslot.booking.application.port.in.ReserveSlots.Failure;
import com.playslot.booking.application.port.in.ReserveSlots.Hold;
import com.playslot.booking.application.port.in.ReserveSlots.Quote;
import com.playslot.booking.application.port.in.ReserveSlots.Rejected;
import com.playslot.booking.application.port.out.ReservationStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresReservations implements ReservationStore {

    private static final UUID RESERVE_COLLECTION = new UUID(0, 0);
    private final JdbcTemplate jdbc;
    private final int customerCutoffHours;
    private final boolean customerCancellationAllowed;
    private final int refundBasisPoints;

    PostgresReservations(JdbcTemplate jdbc,
                         @Value("${playslot.booking.cancellation.customer-cutoff-hours}") int customerCutoffHours,
                         @Value("${playslot.booking.cancellation.customer-allowed}") boolean customerCancellationAllowed,
                         @Value("${playslot.booking.cancellation.refund-basis-points}") int refundBasisPoints) {
        if (refundBasisPoints < 0 || refundBasisPoints > 10000) {
            throw new IllegalArgumentException("Customer refund basis points must be between 0 and 10000");
        }
        this.jdbc = jdbc;
        this.customerCutoffHours = customerCutoffHours;
        this.customerCancellationAllowed = customerCancellationAllowed;
        this.refundBasisPoints = refundBasisPoints;
    }

    @Override
    public Optional<CustomerHold> customerHold(UUID customerId, UUID bookingId) {
        return jdbc.query("""
            SELECT b.id, b.total_paise, b.currency, h.expires_at, b.status,
                c.kind = 'HELD' AND c.released_at IS NULL AS active_claim,
                h.expires_at <= clock_timestamp() AS expired
            FROM booking.bookings b
            JOIN booking.slot_holds h ON h.booking_id = b.id
            JOIN booking.court_claims c ON c.id = h.claim_id
            WHERE b.id = ? AND b.customer_user_id = ? AND b.channel = 'CUSTOMER'
            """, (row, index) -> new CustomerHold(
                new ActiveHold(row.getObject("id", UUID.class), row.getLong("total_paise"),
                    row.getString("currency"), row.getObject("expires_at", OffsetDateTime.class).toInstant()),
                row.getString("status"), row.getBoolean("active_claim"), row.getBoolean("expired")),
            bookingId, customerId).stream().findFirst();
    }

    @Override
    public Optional<Receipt> acquireReceipt(UUID customerId, String key, byte[] hash) {
        int inserted = jdbc.update("""
            INSERT INTO booking.idempotency_records (actor_id, operation, target_id, operation_key, request_hash)
            VALUES (?, 'RESERVE', ?, ?, ?)
            ON CONFLICT (actor_id, operation, target_id, operation_key) DO NOTHING
            """, customerId, RESERVE_COLLECTION, key, hash);
        if (inserted == 1) {
            return Optional.empty();
        }
        // A conflicting insert waits for the first transaction. This separate statement
        // sees its committed receipt at READ COMMITTED even if the insert snapshot could not.
        return Optional.of(jdbc.queryForObject("""
            SELECT request_hash, booking_id, response_body->>'holdExpiresAt'
            FROM booking.idempotency_records
            WHERE actor_id = ? AND operation = 'RESERVE' AND target_id = ? AND operation_key = ?
            """, (row, index) -> new Receipt(row.getBytes(1),
                new Hold(row.getObject(2, UUID.class), Instant.parse(row.getString(3)))),
            customerId, RESERVE_COLLECTION, key));
    }

    @Override
    public boolean quoteUsed(UUID quoteId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM booking.bookings WHERE quote_id = ?)", Boolean.class, quoteId));
    }

    @Override
    public Instant databaseTime() {
        return jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    @Override
    public Optional<UUID> lockNextExpiredHold() {
        return jdbc.queryForList("""
            SELECT c.booking_id
            FROM booking.court_claims c
            JOIN booking.bookings b ON b.id = c.booking_id AND b.status = 'PENDING_PAYMENT'
            JOIN booking.court_inventory_gates g ON g.court_id = c.court_id
            WHERE c.kind = 'HELD' AND c.released_at IS NULL AND c.booking_id IS NOT NULL
              AND c.hold_expires_at <= statement_timestamp()
            ORDER BY c.hold_expires_at, c.booking_id
            LIMIT 1 FOR UPDATE OF g SKIP LOCKED
            """, UUID.class).stream().findFirst();
    }

    @Override
    public boolean expireLockedHold(UUID bookingId, Instant now) {
        return jdbc.update("""
            WITH released AS (
                UPDATE booking.court_claims c SET released_at = ?
                FROM booking.bookings b, booking.slot_holds h
                WHERE c.id = h.claim_id AND b.id = h.booking_id AND b.id = ?
                  AND b.status = 'PENDING_PAYMENT' AND h.expires_at <= ?
                  AND c.kind = 'HELD' AND c.released_at IS NULL
                RETURNING c.booking_id
            )
            UPDATE booking.bookings b SET status = 'EXPIRED', updated_at = ?
            FROM released WHERE b.id = released.booking_id AND b.status = 'PENDING_PAYMENT'
            """, utc(now), bookingId, utc(now), utc(now)) == 1;
    }

    @Override
    public void expireOverlappingHolds(UUID courtId, Instant start, Instant end, Instant now) {
        jdbc.update("""
            WITH released AS (
                UPDATE booking.court_claims SET released_at = ?
                WHERE court_id = ? AND kind = 'HELD' AND released_at IS NULL AND hold_expires_at <= ?
                  AND tstzrange(starts_at, ends_at, '[)') && tstzrange(?, ?, '[)')
                RETURNING booking_id
            )
            UPDATE booking.bookings b SET status = 'EXPIRED', updated_at = ?
            FROM released WHERE b.id = released.booking_id
            """, utc(now), courtId, utc(now), utc(start), utc(end), utc(now));
    }

    @Override
    public void insert(Quote quote, List<Line> lines, long total, Hold hold, Instant now) {
        var id = hold.bookingId();
        var claim = UUID.randomUUID();
        var start = utc(lines.getFirst().start());
        var end = utc(lines.getLast().end());
        try {
            int written = jdbc.update("""
                INSERT INTO booking.bookings (id, court_id, sport_id, customer_user_id, created_by, quote_id,
                    channel, status, starts_at, ends_at, total_paise, cancellation_policy_snapshot, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'CUSTOMER', 'PENDING_PAYMENT', ?, ?, ?,
                    jsonb_build_object('customerCutoffHours', ?::integer, 'customerCancellationAllowed', ?::boolean,
                        'refundBasisPoints', ?::integer)
                        || CAST(? AS jsonb), ?, ?)
                ON CONFLICT (quote_id) DO NOTHING
                """, id, quote.courtId(), quote.sportId(), quote.customerId(), quote.customerId(), quote.id(),
                start, end, total, customerCutoffHours, customerCancellationAllowed, refundBasisPoints,
                quote.cancellationPolicySnapshot(), utc(now), utc(now));
            if (written == 0) {
                throw new Rejected(Failure.QUOTE_USED);
            }
            for (int index = 0; index < lines.size(); index++) {
                var line = lines.get(index);
                jdbc.update("""
                    INSERT INTO booking.booking_items (booking_id, court_id, item_no, slot_id, starts_at, ends_at,
                        amount_paise, pricing_revision_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, quote.courtId(), index + 1, line.slotId(), utc(line.start()), utc(line.end()),
                    line.amountPaise(), line.pricingRevisionId());
            }
            jdbc.update("""
                INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at, hold_expires_at,
                    booking_id, created_at) VALUES (?, ?, 'HELD', ?, ?, ?, ?, ?)
                """, claim, quote.courtId(), start, end, utc(hold.expiresAt()), id, utc(now));
            jdbc.update("""
                INSERT INTO booking.slot_holds (booking_id, claim_id, expires_at, created_at) VALUES (?, ?, ?, ?)
                """, id, claim, utc(hold.expiresAt()), utc(now));
        } catch (DataIntegrityViolationException error) {
            if (error.getMostSpecificCause() instanceof SQLException sql && "23P01".equals(sql.getSQLState())) {
                throw new Rejected(Failure.SLOT_UNAVAILABLE);
            }
            throw error;
        }
    }

    @Override
    public void completeReceipt(UUID customerId, String key, Hold hold) {
        int updated = jdbc.update("""
            UPDATE booking.idempotency_records
            SET booking_id = ?, response_status = 201,
                response_body = jsonb_build_object('bookingId', ?::text, 'holdExpiresAt', ?::text)
            WHERE actor_id = ? AND operation = 'RESERVE' AND target_id = ? AND operation_key = ?
            """, hold.bookingId(), hold.bookingId().toString(), hold.expiresAt().toString(), customerId,
            RESERVE_COLLECTION, key);
        if (updated != 1) {
            throw new IllegalStateException("Reservation receipt was not completed");
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
