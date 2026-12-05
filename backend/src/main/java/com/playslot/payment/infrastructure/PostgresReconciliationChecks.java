package com.playslot.payment.infrastructure;

import java.util.List;
import java.util.UUID;

import com.playslot.payment.application.port.in.PaymentReconciliationAlerts.Alert;
import com.playslot.payment.application.port.out.ReconciliationChecks;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class PostgresReconciliationChecks implements ReconciliationChecks {
    private static final Logger LOG = LoggerFactory.getLogger(PostgresReconciliationChecks.class);
    private final JdbcTemplate jdbc;
    private final MeterRegistry metrics;

    PostgresReconciliationChecks(JdbcTemplate jdbc, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    @Override
    public List<Check> claim(String merchant) {
        UUID token = UUID.randomUUID();
        return jdbc.query("""
            WITH account AS (
                SELECT id FROM payment.provider_accounts
                WHERE provider_code = 'RAZORPAY' AND merchant_reference = ? AND enabled
            ), subjects AS (
                SELECT 'ORDER' AS kind, o.id, o.provider_account_id, o.updated_at, o.status,
                    o.provider_order_id, null::varchar AS provider_payment_id, null::varchar AS provider_refund_id,
                    o.amount_paise, o.currency, 0::bigint AS refunded_paise, false AS applied,
                    b.status = 'PENDING_PAYMENT' AS booking_pending
                FROM account p JOIN payment.payment_orders o ON o.provider_account_id = p.id
                JOIN booking.bookings b ON b.id = o.booking_id
                WHERE o.status IN ('ORDER_PENDING', 'ORDER_UNKNOWN')
                    OR (o.status = 'ORDER_READY' AND
                        (b.status = 'PENDING_PAYMENT' OR o.updated_at > now() - interval '24 hours'))
                    OR EXISTS (SELECT 1 FROM payment.reconciliation_checks c WHERE c.subject_type = 'ORDER'
                        AND c.subject_id = o.id AND c.finding IS NOT NULL AND c.resolved_at IS NULL)
                UNION ALL
                SELECT 'ATTEMPT', a.id, a.provider_account_id, a.updated_at, a.status, o.provider_order_id,
                    a.provider_payment_id, null, coalesce(a.captured_paise, a.amount_paise), a.currency,
                    0, EXISTS (SELECT 1 FROM booking.capture_applications x WHERE x.payment_attempt_id = a.id), false
                FROM account p JOIN payment.payment_attempts a ON a.provider_account_id = p.id
                JOIN payment.payment_orders o ON o.id = a.order_id
                WHERE a.status = 'AUTHORIZED' OR a.updated_at > now() - interval '24 hours'
                    OR EXISTS (SELECT 1 FROM payment.reconciliation_checks c WHERE c.subject_type = 'ATTEMPT'
                        AND c.subject_id = a.id AND c.finding IS NOT NULL AND c.resolved_at IS NULL)
                UNION ALL
                SELECT 'REFUND', r.id, r.provider_account_id, r.updated_at, r.status, null,
                    a.provider_payment_id, r.provider_refund_id, r.amount_paise, r.currency, 0, false, false
                FROM account p JOIN payment.refunds r ON r.provider_account_id = p.id
                JOIN payment.payment_attempts a ON a.id = r.payment_attempt_id
                WHERE r.status IN ('PENDING', 'UNKNOWN', 'SUBMITTED')
                    OR r.updated_at > now() - interval '24 hours'
                    OR EXISTS (SELECT 1 FROM payment.reconciliation_checks c WHERE c.subject_type = 'REFUND'
                        AND c.subject_id = r.id AND c.finding IS NOT NULL AND c.resolved_at IS NULL)
            ), due AS MATERIALIZED (
                SELECT s.* FROM subjects s LEFT JOIN payment.reconciliation_checks c
                    ON c.subject_type = s.kind AND c.subject_id = s.id
                WHERE s.updated_at <= now() - interval '15 minutes'
                    AND (c.next_check_at IS NULL OR c.next_check_at <= now())
                ORDER BY coalesce(c.next_check_at, s.updated_at), s.kind, s.id LIMIT 12
            ), claimed AS (
                INSERT INTO payment.reconciliation_checks (subject_type, subject_id, provider_account_id,
                    next_check_at, claim_token)
                SELECT kind, id, provider_account_id, now() + interval '5 minutes', ? FROM due ORDER BY kind, id
                ON CONFLICT (subject_type, subject_id) DO UPDATE
                    SET next_check_at = excluded.next_check_at, claim_token = excluded.claim_token
                    WHERE payment.reconciliation_checks.next_check_at <= now()
                RETURNING subject_type, subject_id
            )
            SELECT d.kind, d.id, d.status, d.provider_order_id, d.provider_payment_id, d.provider_refund_id,
                d.amount_paise, d.currency, CASE WHEN d.kind = 'ATTEMPT' AND d.status = 'CAPTURED' THEN (
                    SELECT coalesce(sum(r.amount_paise), 0) FROM payment.refunds r
                    WHERE r.payment_attempt_id = d.id AND r.status = 'SUCCEEDED'
                ) ELSE d.refunded_paise END AS refunded_paise, d.applied, d.booking_pending
            FROM due d JOIN claimed c ON c.subject_type = d.kind AND c.subject_id = d.id
            """, (row, index) -> new Check(Subject.valueOf(row.getString(1)), row.getObject(2, UUID.class), token,
                row.getString(3), row.getString(4), row.getString(5), row.getString(6), row.getLong(7),
                row.getString(8), row.getLong(9), row.getBoolean(10), row.getBoolean(11)), merchant, token);
    }

    @Override
    public void record(Check check, Finding finding, String providerStatus) {
        // Lock only the check row for this write. Provider requests run outside database transactions.
        var transitions = jdbc.query("""
            WITH previous AS (
                SELECT subject_id, finding, resolved_at FROM payment.reconciliation_checks
                WHERE subject_type = ? AND subject_id = ? AND claim_token = ? FOR UPDATE
            ), observation AS (SELECT ?::varchar AS finding, ?::varchar AS provider_status)
            UPDATE payment.reconciliation_checks c
            SET next_check_at = statement_timestamp() + interval '15 minutes',
                checked_at = statement_timestamp(), local_status = ?, provider_status =
                    CASE WHEN o.finding = 'PROVIDER_UNAVAILABLE' AND p.resolved_at IS NULL AND p.finding IS NOT NULL
                         THEN c.provider_status ELSE o.provider_status END,
                finding = CASE WHEN o.finding IS NULL THEN p.finding
                    WHEN o.finding = 'PROVIDER_UNAVAILABLE' AND p.resolved_at IS NULL AND p.finding IS NOT NULL
                    THEN p.finding ELSE o.finding END,
                opened_at = CASE WHEN o.finding IS NOT NULL AND (p.finding IS NULL OR p.resolved_at IS NOT NULL)
                    THEN statement_timestamp() ELSE c.opened_at END,
                resolved_at = CASE WHEN o.finding IS NULL AND p.finding IS NOT NULL
                    THEN coalesce(p.resolved_at, statement_timestamp()) ELSE NULL END
            FROM previous p CROSS JOIN observation o
            WHERE c.subject_type = ? AND c.subject_id = p.subject_id
            RETURNING c.finding, c.resolved_at IS NULL AND
                (c.finding IS DISTINCT FROM p.finding OR p.resolved_at IS NOT NULL) AS changed
            """, (row, index) -> new Transition(row.getString(1), row.getBoolean(2)),
                check.subject().name(), check.id(), check.token(), finding == null ? null : finding.name(),
                providerStatus, check.status(), check.subject().name());
        if (transitions.isEmpty()) return;
        if (finding == Finding.PROVIDER_UNAVAILABLE) {
            metrics.counter("playslot.payment.reconciliation.lookup.failures", "subject", check.subject().name()).increment();
        }
        var transition = transitions.getFirst();
        if (transition.changed()) {
            metrics.counter("playslot.payment.reconciliation.alerts", "subject", check.subject().name(),
                "finding", transition.finding()).increment();
            LOG.warn("Payment reconciliation alert subject={} recordId={} finding={}",
                check.subject(), check.id(), transition.finding());
        }
    }

    private record Transition(String finding, boolean changed) {}

    @Override
    public List<Alert> openAlerts(String merchant) {
        return jdbc.query("""
            SELECT c.subject_type, c.finding, count(*), min(c.opened_at)
            FROM payment.reconciliation_checks c
            JOIN payment.provider_accounts p ON p.id = c.provider_account_id
            WHERE p.provider_code = 'RAZORPAY' AND p.merchant_reference = ? AND p.enabled
                AND c.finding IS NOT NULL AND c.resolved_at IS NULL
            GROUP BY c.subject_type, c.finding ORDER BY c.subject_type, c.finding
            """, (row, index) -> new Alert(row.getString(1), row.getString(2), row.getLong(3),
                row.getTimestamp(4).toInstant()), merchant);
    }
}
