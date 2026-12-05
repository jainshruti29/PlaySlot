package com.playslot.payment.application.port.out;

import java.util.List;
import java.util.UUID;

import com.playslot.payment.application.port.in.PaymentReconciliationAlerts.Alert;

public interface ReconciliationChecks {
    enum Subject { ORDER, ATTEMPT, REFUND }

    enum Finding {
        ORDER_REFERENCE_MISSING, PAYMENT_PENDING, CAPTURE_UNRECORDED, AMOUNT_OR_CURRENCY_MISMATCH,
        PAYMENT_STATE_MISMATCH, CAPTURE_NOT_APPLIED, REFUND_TOTAL_MISMATCH, REFUND_REFERENCE_MISSING,
        REFUND_PENDING, REFUND_STATE_MISMATCH, REFUND_EVIDENCE_MISMATCH, PROVIDER_UNAVAILABLE
    }

    record Check(Subject subject, UUID id, UUID token, String status, String orderId, String paymentId,
                 String refundId, long amountPaise, String currency, long refundedPaise, boolean applied,
                 boolean bookingPending) {}

    List<Check> claim(String merchant);

    void record(Check check, Finding finding, String providerStatus);

    List<Alert> openAlerts(String merchant);
}
