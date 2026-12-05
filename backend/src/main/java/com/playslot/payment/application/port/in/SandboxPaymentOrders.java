package com.playslot.payment.application.port.in;

import java.util.List;
import java.util.UUID;

public interface SandboxPaymentOrders {
    record Checkout(String providerOrderId, String checkoutKeyId) {}
    record Refund(UUID refundId, long amountPaise, String status) {}
    record View(UUID paymentId, UUID bookingId, String status, long amountPaise, String currency,
                Checkout checkout, List<Refund> refunds) {}

    enum Failure { MISSING, HOLD_NOT_PAYABLE, INVALID_REQUEST, UNAVAILABLE }

    final class Rejected extends RuntimeException {
        private final Failure failure;

        public Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    View request(UUID actorId, UUID bookingId, String key);
    View read(UUID actorId, UUID bookingId, UUID paymentId);
}
