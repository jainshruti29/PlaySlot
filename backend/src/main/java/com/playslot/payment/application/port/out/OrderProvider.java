package com.playslot.payment.application.port.out;

import java.util.UUID;

public interface OrderProvider {
    record Created(String id, long amountPaise, String currency, String receipt) {}

    String publicKey();

    Created create(UUID operationId, long amountPaise, String currency);

    final class Uncertain extends RuntimeException {
        public Uncertain() {
            super("Provider order creation could not be verified");
        }
    }
}
