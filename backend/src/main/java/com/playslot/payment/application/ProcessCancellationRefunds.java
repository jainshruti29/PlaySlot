package com.playslot.payment.application;

import com.playslot.payment.application.port.in.ProcessRefunds;
import com.playslot.payment.application.port.out.CaptureLookup;
import com.playslot.payment.application.port.out.OrderProvider;
import com.playslot.payment.application.port.out.RefundProvider;
import com.playslot.payment.application.port.out.RefundWork;
import com.playslot.payment.application.port.out.RefundWork.Job;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class ProcessCancellationRefunds implements ProcessRefunds {

    private final RefundWork work;
    private final RefundProvider provider;
    private final OrderProvider account;
    private final CaptureLookup captures;

    ProcessCancellationRefunds(RefundWork work, RefundProvider provider, OrderProvider account, CaptureLookup captures) {
        this.work = work;
        this.provider = provider;
        this.account = account;
        this.captures = captures;
    }

    @Override
    public void processDue() {
        work.enqueueCancellations(account.publicKey());
        for (int index = 0; index < 8 && !Thread.currentThread().isInterrupted(); index++) {
            var job = work.claim(account.publicKey());
            if (job.isEmpty()) return;
            process(job.get());
        }
    }

    private void process(Job job) {
        if ("PENDING".equals(job.status())) {
            try {
                var facts = captures.fetchCapture(job.paymentId(), null).orElseThrow(OrderProvider.Uncertain::new);
                if (job.amountPaise() < 100 || !job.currency().equals(facts.currency())
                        || facts.amountPaise() - facts.refundedPaise() < job.amountPaise()) {
                    work.finish(job, "FAILED", null);
                    return;
                }
            } catch (OrderProvider.Uncertain unavailable) {
                work.finish(job, "PENDING", null);
                return;
            }
        }

        if (job.refundId() == null && !work.markSubmitting(job)) return;

        try {
            var result = job.refundId() == null
                ? provider.submit(job.paymentId(), job.operationId(), job.amountPaise(), job.currency())
                : provider.fetchRefund(job.paymentId(), job.refundId(), job.amountPaise(), job.currency());
            work.finish(job, result.state().name(), result.id());
        } catch (OrderProvider.Uncertain unavailable) {
            work.finish(job, "UNKNOWN", null);
        }
    }
}
