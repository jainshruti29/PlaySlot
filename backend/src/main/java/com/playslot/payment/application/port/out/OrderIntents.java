package com.playslot.payment.application.port.out;

import java.util.Optional;
import java.util.UUID;

public interface OrderIntents {
    record Intent(UUID id, UUID bookingId, UUID operationId, String publicKey, String status, long amountPaise,
                  String currency, String providerOrderId) {}

    record Claim(Intent intent, boolean created) {}

    Claim claim(UUID bookingId, String merchantReference, long amountPaise, String currency);

    Optional<Intent> find(UUID bookingId);

    void finish(UUID intentId, String providerOrderId);
}
