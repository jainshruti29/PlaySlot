package com.playslot.payment.application.port.out;

import java.util.UUID;

public interface RefundProvider {
    enum State { SUBMITTED, SUCCEEDED, FAILED }
    record Result(String id, State state) {}
    final class MismatchedEvidence extends OrderProvider.Uncertain {}

    Result submit(String paymentId, UUID operationId, long amountPaise, String currency);
    Result fetchRefund(String paymentId, String refundId, long amountPaise, String currency);
}
