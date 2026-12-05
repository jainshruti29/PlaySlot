package com.playslot.payment.application.port.out;

public interface WebhookDecoder {

    record Receipt(String eventId, String eventType, byte[] digest, String orderId,
                   String paymentId, String refundId, boolean requiresVerification) {}

    Receipt verify(String eventId, String signature, byte[] body);
}
