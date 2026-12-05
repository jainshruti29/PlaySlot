package com.playslot.payment.application.port.in;

public interface ReceivePaymentWebhook {

    enum Failure { INVALID_SIGNATURE, INVALID_PAYLOAD, UNAVAILABLE }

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

    void receive(String eventId, String signature, byte[] body);
}
