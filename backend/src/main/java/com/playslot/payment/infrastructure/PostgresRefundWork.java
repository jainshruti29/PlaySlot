package com.playslot.payment.infrastructure;

import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.out.RefundWork;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class PostgresRefundWork implements RefundWork {

    private final JdbcTemplate jdbc;

    PostgresRefundWork(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void enqueueCancellations(String merchant) {
        var events = jdbc.query("""
            SELECT e.event_id, a.id, a.provider_account_id, a.currency, a.captured_paise,
                CASE WHEN ca.actor_scope = 'VENUE' THEN 10000
                    ELSE coalesce((b.cancellation_policy_snapshot->>'refundBasisPoints')::integer, 10000) END
            FROM notification.published_business_events published
            JOIN notification.business_outbox e ON e.event_id = published.event_id
            JOIN booking.bookings b ON b.id = e.booking_id AND b.status = 'CANCELLED'
            JOIN booking.cancellation_audit ca ON ca.booking_id = b.id
            JOIN booking.capture_applications x ON x.booking_id = b.id
            JOIN payment.payment_attempts a ON a.id = x.payment_attempt_id AND a.status = 'CAPTURED'
            JOIN payment.provider_accounts p ON p.id = a.provider_account_id
            WHERE p.provider_code = 'RAZORPAY' AND p.merchant_reference = ? AND p.enabled
              AND e.event_type = 'REFUND_REQUIRED'
              AND NOT EXISTS (SELECT 1 FROM payment.refund_cancellation_receipts r WHERE r.event_id = e.event_id)
            ORDER BY published.published_at, e.event_id LIMIT 8 FOR UPDATE OF published SKIP LOCKED
            """, (row, index) -> new Event(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                row.getObject(3, UUID.class), row.getString(4), row.getLong(5), row.getInt(6)), merchant);
        for (var event : events) {
            jdbc.queryForObject("SELECT id FROM payment.payment_attempts WHERE id = ? FOR UPDATE",
                UUID.class, event.capture());
            jdbc.update("""
                INSERT INTO payment.refunds (id, payment_attempt_id, provider_account_id, operation_id,
                    decision_id, reason_code, amount_paise, currency, captured_paise)
                SELECT ?, ?, ?, ?, ?, 'BOOKING_CANCELLED', budget.amount, ?, ?
                FROM (
                    SELECT least(
                        floor(?::numeric * ? / 10000),
                        ?::numeric - coalesce(sum(amount_paise) FILTER (WHERE status <> 'FAILED'), 0)
                    )::bigint AS amount
                    FROM payment.refunds WHERE payment_attempt_id = ?
                ) budget WHERE budget.amount > 0
                ON CONFLICT (payment_attempt_id, decision_id) DO NOTHING
                """, UUID.randomUUID(), event.capture(), event.account(), event.id(), event.id(),
                event.currency(), event.captured(), event.captured(), event.basisPoints(), event.captured(), event.capture());
            jdbc.update("INSERT INTO payment.refund_cancellation_receipts (event_id) VALUES (?) ON CONFLICT DO NOTHING",
                event.id());
        }
    }

    @Override
    @Transactional
    public Optional<Job> claim(String merchant) {
        UUID lease = UUID.randomUUID();
        return jdbc.query("""
            WITH due AS (
                SELECT r.id, a.provider_payment_id
                FROM payment.refunds r JOIN payment.payment_attempts a ON a.id = r.payment_attempt_id
                JOIN payment.provider_accounts p ON p.id = r.provider_account_id
                WHERE p.provider_code = 'RAZORPAY' AND p.merchant_reference = ? AND p.enabled
                  AND r.status IN ('PENDING', 'UNKNOWN', 'SUBMITTED') AND r.dispatch_attempts < 12
                  AND r.next_dispatch_at <= statement_timestamp()
                  AND (r.lease_expires_at IS NULL OR r.lease_expires_at <= statement_timestamp())
                ORDER BY r.next_dispatch_at, r.id LIMIT 1 FOR UPDATE OF r SKIP LOCKED
            )
            UPDATE payment.refunds r
            SET lease_token = ?, lease_expires_at = statement_timestamp() + interval '45 seconds',
                dispatch_attempts = r.dispatch_attempts + 1
            FROM due WHERE r.id = due.id
            RETURNING r.id, r.operation_id, due.provider_payment_id, r.provider_refund_id,
                r.amount_paise, r.currency, r.status
            """, (row, index) -> new Job(row.getObject(1, UUID.class), row.getObject(2, UUID.class), lease,
                row.getString(3), row.getString(4), row.getLong(5), row.getString(6), row.getString(7)),
            merchant, lease).stream().findFirst();
    }

    @Override
    public boolean markSubmitting(Job job) {
        return jdbc.update("""
            UPDATE payment.refunds SET status = 'UNKNOWN', updated_at = greatest(updated_at, now())
            WHERE id = ? AND lease_token = ? AND lease_expires_at > clock_timestamp()
            """, job.id(), job.lease()) == 1;
    }

    @Override
    public void finish(Job job, String status, String providerRefundId) {
        jdbc.update("""
            UPDATE payment.refunds
            SET status = ?, provider_refund_id = coalesce(?, provider_refund_id),
                verified_at = CASE WHEN ? IN ('SUCCEEDED','FAILED') THEN greatest(created_at, now()) ELSE verified_at END,
                updated_at = greatest(updated_at, now()), next_dispatch_at = now() + interval '30 seconds',
                lease_token = NULL, lease_expires_at = NULL
            WHERE id = ? AND lease_token = ?
            """, status, providerRefundId, status, job.id(), job.lease());
    }

    private record Event(UUID id, UUID capture, UUID account, String currency, long captured, int basisPoints) {}
}
