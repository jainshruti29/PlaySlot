package com.playslot.payment.application.port.out;

public interface PaymentStateLookup {
    enum State { CREATED, AUTHORIZED, CAPTURED, REFUNDED, FAILED }

    record Payment(String orderId, long amountPaise, String currency, State state, long refundedPaise) {}

    Payment fetchPayment(String paymentId);
}
