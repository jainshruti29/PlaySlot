package com.playslot.payment.application.port.out;

import java.util.UUID;

public interface OrderProvider {
    record Created(String id, long amountPaise, String currency, String receipt) {}

    String publicKey();

    Created create(UUID operationId, long amountPaise, String currency);

    class Uncertain extends RuntimeException {
        public Uncertain() {
            super("Payment provider response could not be verified");
        }
    }
}
