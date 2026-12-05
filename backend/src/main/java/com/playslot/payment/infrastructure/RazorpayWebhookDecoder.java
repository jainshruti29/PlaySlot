package com.playslot.payment.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.playslot.payment.application.port.in.ReceivePaymentWebhook.Failure;
import com.playslot.payment.application.port.in.ReceivePaymentWebhook.Rejected;
import com.playslot.payment.application.port.out.WebhookDecoder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "playslot.payment.razorpay.webhook.enabled", havingValue = "true")
class RazorpayWebhookDecoder implements WebhookDecoder {

    private static final Set<String> PAYMENT_EVENTS = Set.of("payment.authorized", "payment.captured", "payment.failed");
    private static final Set<String> REFUND_EVENTS = Set.of("refund.created", "refund.processed", "refund.failed");
    private final JsonMapper json = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();
    private final String accountId;
    private final SecretKeySpec secret;
    private final SecretKeySpec previousSecret;

    RazorpayWebhookDecoder(@Value("${playslot.payment.razorpay.webhook.account-id}") String accountId,
                           @Value("${playslot.payment.razorpay.webhook.secret}") String secret,
                           @Value("${playslot.payment.razorpay.webhook.previous-secret}") String previousSecret) {
        if (!accountId.matches("acc_[a-zA-Z0-9]{1,154}") || secret.isBlank()) {
            throw new IllegalArgumentException("Configure a Razorpay webhook account ID and secret");
        }
        this.accountId = accountId;
        this.secret = key(secret);
        this.previousSecret = previousSecret.isBlank() ? null : key(previousSecret);
    }

    @Override
    public Receipt verify(String eventId, String signature, byte[] body) {
        if (signature == null || !signature.matches("[0-9a-fA-F]{64}")) {
            throw new Rejected(Failure.INVALID_SIGNATURE);
        }
        byte[] signed = HexFormat.of().parseHex(signature);
        boolean valid = MessageDigest.isEqual(signed, hmac(secret, body));
        if (previousSecret != null) {
            valid |= MessageDigest.isEqual(signed, hmac(previousSecret, body));
        }
        if (!valid) {
            throw new Rejected(Failure.INVALID_SIGNATURE);
        }
        if (eventId == null || !eventId.matches("[a-zA-Z0-9_.-]{1,160}")) {
            throw new Rejected(Failure.INVALID_PAYLOAD);
        }

        JsonNode event;
        try {
            event = json.readTree(body);
        } catch (JacksonException invalid) {
            throw new Rejected(Failure.INVALID_PAYLOAD);
        }
        if (event == null || !event.isObject() || !"event".equals(event.path("entity").asText())) {
            throw new Rejected(Failure.INVALID_PAYLOAD);
        }
        if (!accountId.equals(event.path("account_id").asText())) {
            throw new Rejected(Failure.INVALID_SIGNATURE);
        }

        var type = event.path("event").asText("");
        if (!type.matches("[a-zA-Z0-9_.-]{1,80}")) {
            throw new Rejected(Failure.INVALID_PAYLOAD);
        }
        var payload = event.path("payload");
        byte[] digest = digest(body);
        if (PAYMENT_EVENTS.contains(type)) {
            var payment = payload.path("payment").path("entity");
            return new Receipt(eventId, type, digest, id(payment, "order_id", "order_", true),
                id(payment, "id", "pay_", false), null, true);
        }
        if ("order.paid".equals(type)) {
            var order = payload.path("order").path("entity");
            var payment = payload.path("payment").path("entity");
            String orderId = id(order, "id", "order_", false);
            String paymentOrder = id(payment, "order_id", "order_", true);
            if (paymentOrder != null && !orderId.equals(paymentOrder)) {
                throw new Rejected(Failure.INVALID_PAYLOAD);
            }
            return new Receipt(eventId, type, digest, orderId, id(payment, "id", "pay_", true), null, true);
        }
        if (REFUND_EVENTS.contains(type)) {
            var refund = payload.path("refund").path("entity");
            return new Receipt(eventId, type, digest, null, id(refund, "payment_id", "pay_", false),
                id(refund, "id", "rfnd_", false), true);
        }
        return new Receipt(eventId, type, digest, null, null, null, false);
    }

    private static String id(JsonNode entity, String field, String prefix, boolean optional) {
        var value = entity.path(field);
        if (optional && (value.isMissingNode() || value.isNull())) {
            return null;
        }
        if (!value.isString() || !value.asText().matches(prefix + "[a-zA-Z0-9]{1,154}")) {
            throw new Rejected(Failure.INVALID_PAYLOAD);
        }
        return value.asText();
    }

    private static SecretKeySpec key(String secret) {
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private static byte[] hmac(SecretKeySpec secret, byte[] body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(secret);
            return mac.doFinal(body);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC is unavailable", failure);
        }
    }

    private static byte[] digest(byte[] body) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(body);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }
}
