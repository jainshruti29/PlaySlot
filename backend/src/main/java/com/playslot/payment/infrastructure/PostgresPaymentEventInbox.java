package com.playslot.payment.infrastructure;

import java.security.MessageDigest;
import java.util.UUID;

import com.playslot.payment.application.port.in.ReceivePaymentWebhook.Failure;
import com.playslot.payment.application.port.in.ReceivePaymentWebhook.Rejected;
import com.playslot.payment.application.port.out.PaymentEventInbox;
import com.playslot.payment.application.port.out.WebhookDecoder.Receipt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnProperty(name = "playslot.payment.razorpay.webhook.enabled", havingValue = "true")
class PostgresPaymentEventInbox implements PaymentEventInbox {

    private final JdbcTemplate jdbc;
    private final String merchantReference;

    PostgresPaymentEventInbox(JdbcTemplate jdbc,
                              @Value("${playslot.payment.razorpay.key-id}") String merchantReference) {
        if (!merchantReference.matches("rzp_test_[a-zA-Z0-9]+")) {
            throw new IllegalArgumentException("Configure the Razorpay Test Mode key ID for webhook routing");
        }
        this.jdbc = jdbc;
        this.merchantReference = merchantReference;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void record(Receipt receipt) {
        jdbc.update("""
            INSERT INTO payment.provider_accounts (id, provider_code, merchant_reference)
            VALUES (?, 'RAZORPAY', ?) ON CONFLICT (provider_code, merchant_reference) DO NOTHING
            """, UUID.randomUUID(), merchantReference);
        UUID account = jdbc.queryForObject("""
            SELECT id FROM payment.provider_accounts
            WHERE provider_code = 'RAZORPAY' AND merchant_reference = ? AND enabled
            """, UUID.class, merchantReference);
        if (account == null) throw new Rejected(Failure.UNAVAILABLE);

        int inserted = jdbc.update("""
            INSERT INTO payment.payment_events (provider_account_id, provider_event_id, event_type,
                body_sha256, provider_order_id, provider_payment_id, provider_refund_id, status, processed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN NULL ELSE now() END)
            ON CONFLICT (provider_account_id, provider_event_id) DO NOTHING
            """, account, receipt.eventId(), receipt.eventType(), receipt.digest(), receipt.orderId(),
            receipt.paymentId(), receipt.refundId(), receipt.requiresVerification() ? "RECEIVED" : "IGNORED",
            receipt.requiresVerification());
        if (inserted == 1) return;

        byte[] original = jdbc.queryForObject("""
            SELECT body_sha256 FROM payment.payment_events
            WHERE provider_account_id = ? AND provider_event_id = ?
            """, byte[].class, account, receipt.eventId());
        if (!MessageDigest.isEqual(original, receipt.digest())) {
            jdbc.update("""
                INSERT INTO payment.payment_event_conflicts
                    (provider_account_id, provider_event_id, conflicting_body_sha256)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """, account, receipt.eventId(), receipt.digest());
        }
    }
}
