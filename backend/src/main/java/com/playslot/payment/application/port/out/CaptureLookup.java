package com.playslot.payment.application.port.out;

import java.util.Optional;

public interface CaptureLookup {
    record Verified(String paymentId, String orderId, long amountPaise, String currency, long refundedPaise) {}

    Optional<Verified> fetchCapture(String paymentId, String orderId);
}
