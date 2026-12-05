package com.playslot.payment.application;

import java.util.List;
import java.util.Objects;

import com.playslot.payment.application.port.in.PaymentReconciliationAlerts;
import com.playslot.payment.application.port.in.ReconcilePayments;
import com.playslot.payment.application.port.out.CaptureLookup;
import com.playslot.payment.application.port.out.OrderProvider;
import com.playslot.payment.application.port.out.PaymentStateLookup;
import com.playslot.payment.application.port.out.ReconciliationChecks;
import com.playslot.payment.application.port.out.ReconciliationChecks.Check;
import com.playslot.payment.application.port.out.ReconciliationChecks.Finding;
import com.playslot.payment.application.port.out.RefundProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class ComparePaymentState implements ReconcilePayments, PaymentReconciliationAlerts {
    private final ReconciliationChecks checks;
    private final OrderProvider account;
    private final CaptureLookup captures;
    private final PaymentStateLookup payments;
    private final RefundProvider refunds;

    ComparePaymentState(ReconciliationChecks checks, OrderProvider account, CaptureLookup captures,
                        PaymentStateLookup payments, RefundProvider refunds) {
        this.checks = checks;
        this.account = account;
        this.captures = captures;
        this.payments = payments;
        this.refunds = refunds;
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public List<Alert> openAlerts() {
        return checks.openAlerts(account.publicKey());
    }

    @Override
    public void reconcileDue() {
        for (var check : checks.claim(account.publicKey())) {
            if (Thread.currentThread().isInterrupted()) return;
            var result = compare(check);
            checks.record(check, result.finding(), result.providerStatus());
        }
    }

    private Result compare(Check check) {
        try {
            return switch (check.subject()) {
                case ORDER -> order(check);
                case ATTEMPT -> attempt(check);
                case REFUND -> refund(check);
            };
        } catch (RefundProvider.MismatchedEvidence mismatch) {
            return new Result(Finding.REFUND_EVIDENCE_MISMATCH, null);
        } catch (OrderProvider.Uncertain unavailable) {
            return new Result(Finding.PROVIDER_UNAVAILABLE, null);
        }
    }

    private Result order(Check check) {
        if ("CAPTURED".equals(check.status())) return new Result(null, null);
        if (check.orderId() == null) return new Result(Finding.ORDER_REFERENCE_MISSING, null);
        var capture = captures.fetchCapture(null, check.orderId());
        if (capture.isEmpty()) return new Result(check.bookingPending() ? Finding.PAYMENT_PENDING : null, "NO_CAPTURE");
        var evidence = capture.get();
        var finding = !check.orderId().equals(evidence.orderId())
            || !matchesAmount(check, evidence.amountPaise(), evidence.currency())
            ? Finding.AMOUNT_OR_CURRENCY_MISMATCH : Finding.CAPTURE_UNRECORDED;
        return new Result(finding, "CAPTURED");
    }

    private Result attempt(Check check) {
        var evidence = payments.fetchPayment(check.paymentId());
        String state = evidence.state().name();
        boolean captured = "CAPTURED".equals(check.status());
        boolean providerCaptured = "CAPTURED".equals(state) || "REFUNDED".equals(state);
        if (!matchesAmount(check, evidence.amountPaise(), evidence.currency())) {
            return new Result(Finding.AMOUNT_OR_CURRENCY_MISMATCH, state);
        }
        if (!Objects.equals(check.orderId(), evidence.orderId())
                || !(captured ? providerCaptured : check.status().equals(state))) {
            return new Result(Finding.PAYMENT_STATE_MISMATCH, state);
        }
        if (captured && !check.applied()) return new Result(Finding.CAPTURE_NOT_APPLIED, state);
        if (captured && check.refundedPaise() != evidence.refundedPaise()) {
            return new Result(Finding.REFUND_TOTAL_MISMATCH, state);
        }
        return new Result("AUTHORIZED".equals(state) ? Finding.PAYMENT_PENDING : null, state);
    }

    private Result refund(Check check) {
        if (check.refundId() == null) {
            return new Result("FAILED".equals(check.status()) ? null : Finding.REFUND_REFERENCE_MISSING, null);
        }
        String state = refunds.fetchRefund(check.paymentId(), check.refundId(), check.amountPaise(),
            check.currency()).state().name();
        if (!check.status().equals(state)) return new Result(Finding.REFUND_STATE_MISMATCH, state);
        return new Result("SUBMITTED".equals(state) ? Finding.REFUND_PENDING : null, state);
    }

    private static boolean matchesAmount(Check check, long amount, String currency) {
        return check.amountPaise() == amount && check.currency().equals(currency);
    }

    private record Result(Finding finding, String providerStatus) {}
}
