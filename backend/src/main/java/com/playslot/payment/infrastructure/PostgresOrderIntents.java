package com.playslot.payment.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.in.SandboxPaymentOrders;
import com.playslot.payment.application.port.in.SandboxPaymentOrders.Refund;
import com.playslot.payment.application.port.out.OrderIntents;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class PostgresOrderIntents implements OrderIntents {

    private final JdbcTemplate jdbc;

    PostgresOrderIntents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public Claim claim(UUID bookingId, String merchantReference, long amountPaise, String currency) {
        jdbc.update("""
            INSERT INTO payment.provider_accounts (id, provider_code, merchant_reference)
            VALUES (?, 'RAZORPAY', ?) ON CONFLICT (provider_code, merchant_reference) DO NOTHING
            """, UUID.randomUUID(), merchantReference);
        int created = jdbc.update("""
            INSERT INTO payment.payment_orders
                (id, booking_id, provider_account_id, order_operation_id, amount_paise, currency, status)
            SELECT ?, ?, id, ?, ?, ?, 'ORDER_PENDING'
            FROM payment.provider_accounts WHERE provider_code = 'RAZORPAY' AND merchant_reference = ? AND enabled
            ON CONFLICT (booking_id) DO NOTHING
            """, UUID.randomUUID(), bookingId, UUID.randomUUID(), amountPaise, currency, merchantReference);
        return new Claim(find(bookingId).orElseThrow(() -> new SandboxPaymentOrders.Rejected(SandboxPaymentOrders.Failure.UNAVAILABLE)), created == 1);
    }

    @Override
    public Optional<Intent> find(UUID bookingId) {
        return jdbc.query("""
            SELECT o.id, o.booking_id, o.order_operation_id, a.merchant_reference,
                o.status, o.amount_paise, o.currency, o.provider_order_id
            FROM payment.payment_orders o JOIN payment.provider_accounts a ON a.id = o.provider_account_id
            WHERE o.booking_id = ?
            """, (row, index) -> new Intent(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                row.getObject(3, UUID.class), row.getString(4), row.getString(5), row.getLong(6),
                row.getString(7), row.getString(8)), bookingId).stream().findFirst();
    }

    @Override
    public List<Refund> refunds(UUID intentId) {
        return jdbc.query("""
            SELECT r.id, r.amount_paise, r.status
            FROM payment.refunds r JOIN payment.payment_attempts a ON a.id = r.payment_attempt_id
            WHERE a.order_id = ?
            ORDER BY r.created_at, r.id
            """, (row, index) -> new Refund(row.getObject(1, UUID.class), row.getLong(2), row.getString(3)), intentId);
    }

    @Override
    public void finish(UUID intentId, String providerOrderId) {
        jdbc.update("""
            UPDATE payment.payment_orders SET status = ?, provider_order_id = ?, updated_at = clock_timestamp()
            WHERE id = ? AND status = 'ORDER_PENDING'
            """, providerOrderId == null ? "ORDER_UNKNOWN" : "ORDER_READY", providerOrderId, intentId);
    }
}
