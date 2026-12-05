package com.playslot.payment.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.out.CaptureLookup.Verified;
import com.playslot.payment.application.port.out.CaptureWork;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnProperty(name = {"playslot.payment.razorpay.enabled", "playslot.payment.razorpay.webhook.enabled"},
    havingValue = "true")
class PostgresCaptureWork implements CaptureWork {
    private final JdbcTemplate jdbc;

    PostgresCaptureWork(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Event> due(String merchantReference, int limit) {
        return jdbc.query("""
            SELECT e.provider_account_id, e.provider_event_id, e.provider_order_id,
                e.provider_payment_id, e.verification_attempts
            FROM payment.payment_events e JOIN payment.provider_accounts a ON a.id = e.provider_account_id
            WHERE a.provider_code = 'RAZORPAY' AND a.merchant_reference = ? AND a.enabled
                AND e.status = 'RECEIVED' AND e.event_type IN ('payment.captured', 'order.paid')
                AND e.next_verification_at <= statement_timestamp()
            ORDER BY e.next_verification_at, e.received_at, e.provider_event_id LIMIT ?
            """, (row, index) -> new Event(row.getObject(1, UUID.class), row.getString(2), row.getString(3),
                row.getString(4), row.getInt(5)), merchantReference, limit);
    }

    @Override
    public Optional<Order> order(Event event, String orderRef) {
        return jdbc.query("""
            SELECT id, booking_id, amount_paise, currency FROM payment.payment_orders
            WHERE provider_account_id = ? AND provider_order_id = ?
            """, (row, index) -> new Order(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                row.getLong(3), row.getString(4)), event.account(), orderRef).stream().findFirst();
    }

    @Override
    public boolean lock(Event event) {
        return !jdbc.queryForList("""
            SELECT provider_event_id FROM payment.payment_events
            WHERE provider_account_id = ? AND provider_event_id = ? AND status = 'RECEIVED'
              AND next_verification_at <= clock_timestamp()
            FOR UPDATE
            """, String.class, event.account(), event.id()).isEmpty();
    }

    @Override
    public Optional<UUID> saveCapture(Event event, Order order, Verified capture) {
        jdbc.update("""
            INSERT INTO payment.payment_attempts
                (id, order_id, provider_account_id, provider_payment_id, source_event_id, status,
                 amount_paise, currency, captured_paise, observed_at, verified_at)
            VALUES (?, ?, ?, ?, ?, 'CAPTURED', ?, ?, ?, now(), now())
            ON CONFLICT (provider_account_id, provider_payment_id) DO UPDATE
                SET status = 'CAPTURED', amount_paise = excluded.amount_paise, currency = excluded.currency,
                    captured_paise = excluded.captured_paise, observed_at = excluded.observed_at,
                    verified_at = excluded.verified_at, source_event_id = excluded.source_event_id,
                    updated_at = greatest(payment.payment_attempts.updated_at, now())
            WHERE payment.payment_attempts.order_id = excluded.order_id AND payment.payment_attempts.status <> 'CAPTURED'
            """, UUID.randomUUID(), order.id(), event.account(), capture.paymentId(), event.id(),
            capture.amountPaise(), capture.currency(), capture.amountPaise());
        return jdbc.queryForList("""
            SELECT id FROM payment.payment_attempts
            WHERE provider_account_id = ? AND provider_payment_id = ? AND order_id = ?
                AND status = 'CAPTURED' AND captured_paise = ? AND currency = ?
            """, UUID.class, event.account(), capture.paymentId(), order.id(), capture.amountPaise(),
            capture.currency()).stream().findFirst();
    }

    @Override
    public void updateOrder(Order order) {
        jdbc.update("""
            UPDATE payment.payment_orders SET status = 'CAPTURED', updated_at = greatest(updated_at, now())
            WHERE id = ? AND status <> 'CAPTURED'
            """, order.id());
    }

    @Override
    public void review(Event event, UUID attemptId, String reason) {
        jdbc.update("""
            INSERT INTO payment.capture_reconciliation
                (provider_account_id, provider_event_id, payment_attempt_id, reason_code)
            VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
            """, event.account(), event.id(), attemptId, reason);
    }

    @Override
    public void finish(Event event, String failure) {
        jdbc.update("""
            UPDATE payment.payment_events SET status = ?, failure_code = ?,
                processed_at = greatest(received_at, now())
            WHERE provider_account_id = ? AND provider_event_id = ?
            """, failure == null ? "VERIFIED" : "REJECTED", failure, event.account(), event.id());
    }

    @Override
    public void retry(Event event) {
        jdbc.update("""
            UPDATE payment.payment_events
            SET verification_attempts = verification_attempts + 1, next_verification_at = now() + interval '30 seconds'
            WHERE provider_account_id = ? AND provider_event_id = ?
            """, event.account(), event.id());
    }
}
