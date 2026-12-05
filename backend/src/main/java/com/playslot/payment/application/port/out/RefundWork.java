package com.playslot.payment.application.port.out;

import java.util.Optional;
import java.util.UUID;

public interface RefundWork {
    record Job(UUID id, UUID operationId, UUID lease, String paymentId, String refundId,
               long amountPaise, String currency, String status) {}

    void enqueueCancellations(String merchant);
    Optional<Job> claim(String merchant);
    boolean markSubmitting(Job job);
    void finish(Job job, String status, String providerRefundId);
}
