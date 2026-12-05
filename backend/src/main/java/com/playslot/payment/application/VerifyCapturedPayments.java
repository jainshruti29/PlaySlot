package com.playslot.payment.application;

import java.util.Objects;
import java.util.UUID;

import com.playslot.booking.application.port.in.ConfirmBookingCapture;
import com.playslot.payment.application.port.in.ProcessPaymentCaptures;
import com.playslot.payment.application.port.out.CaptureLookup;
import com.playslot.payment.application.port.out.CaptureLookup.Verified;
import com.playslot.payment.application.port.out.CaptureWork;
import com.playslot.payment.application.port.out.CaptureWork.Event;
import com.playslot.payment.application.port.out.CaptureWork.Order;
import com.playslot.payment.application.port.out.OrderProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(name = {"playslot.payment.razorpay.enabled", "playslot.payment.razorpay.webhook.enabled"},
    havingValue = "true")
class VerifyCapturedPayments implements ProcessPaymentCaptures {
    private static final Logger LOG = LoggerFactory.getLogger(VerifyCapturedPayments.class);
    private static final int MAX_ATTEMPTS = 12;
    private final CaptureLookup provider;
    private final OrderProvider account;
    private final CaptureWork work;
    private final ConfirmBookingCapture booking;
    private final TransactionTemplate writes;

    VerifyCapturedPayments(CaptureLookup provider, OrderProvider account, CaptureWork work,
                           ConfirmBookingCapture booking, PlatformTransactionManager transactions) {
        this.provider = provider;
        this.account = account;
        this.work = work;
        this.booking = booking;
        writes = new TransactionTemplate(transactions);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public void processDue() {
        for (var event : work.due(account.publicKey(), 8)) {
            if (Thread.currentThread().isInterrupted()) return;
            try {
                process(event);
            } catch (RuntimeException failed) {
                // A deadline crossed inside V23 rolls back this attempt. The still-due receipt is retried.
                LOG.warn("Capture processing will retry error={}", failed.getClass().getSimpleName());
            }
        }
    }

    private void process(Event event) {
        Verified capture;
        try {
            capture = provider.fetchCapture(event.paymentRef(), event.orderRef()).orElse(null);
        } catch (OrderProvider.Uncertain unavailable) {
            defer(event);
            return;
        }
        if (capture == null) {
            defer(event);
            return;
        }
        if ((event.orderRef() != null && !Objects.equals(event.orderRef(), capture.orderId()))
                || (event.paymentRef() != null && !Objects.equals(event.paymentRef(), capture.paymentId()))) {
            writes.executeWithoutResult(status -> {
                if (work.lock(event)) reject(event, null, "PROVIDER_MISMATCH");
            });
            return;
        }

        var order = work.order(event, capture.orderId()).orElse(null);
        if (order == null) {
            defer(event);
            return;
        }
        writes.executeWithoutResult(status -> apply(event, order, capture));
    }

    private void apply(Event event, Order order, Verified capture) {
        booking.lock(order.bookingId());
        if (!work.lock(event)) return;
        UUID attempt = work.saveCapture(event, order, capture).orElse(null);
        if (attempt == null) {
            reject(event, null, "PROVIDER_MISMATCH");
            return;
        }
        if (order.amountPaise() != capture.amountPaise() || !order.currency().equals(capture.currency())) {
            reject(event, attempt, "AMOUNT_MISMATCH");
            return;
        }
        if (capture.refundedPaise() > 0) {
            work.review(event, attempt, "PROVIDER_REFUNDED");
        } else {
            var outcome = booking.apply(order.bookingId(), attempt, capture.amountPaise(), capture.currency());
            if (outcome == ConfirmBookingCapture.Outcome.AMOUNT_MISMATCH) {
                reject(event, attempt, outcome.name());
                return;
            }
            if (outcome == ConfirmBookingCapture.Outcome.HOLD_UNAVAILABLE
                    || outcome == ConfirmBookingCapture.Outcome.EXTRA_CAPTURE) {
                work.review(event, attempt, outcome.name());
            }
        }
        work.updateOrder(order);
        work.finish(event, null);
    }

    private void defer(Event event) {
        writes.executeWithoutResult(status -> {
            if (!work.lock(event)) return;
            if (event.retries() + 1 >= MAX_ATTEMPTS) {
                reject(event, null, "VERIFICATION_UNRESOLVED");
            } else {
                work.retry(event);
            }
        });
    }

    private void reject(Event event, UUID attemptId, String reason) {
        work.review(event, attemptId, reason);
        work.finish(event, reason);
    }
}
