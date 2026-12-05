package com.playslot.payment.infrastructure;

import com.playslot.payment.application.port.in.ReconcilePayments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = {"playslot.payment.razorpay.enabled",
    "playslot.payment.razorpay.reconciliation-scheduling.enabled"}, havingValue = "true")
class PaymentReconciliationJob {
    private final ReconcilePayments reconciliation;

    PaymentReconciliationJob(ReconcilePayments reconciliation) {
        this.reconciliation = reconciliation;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler paymentReconciliationScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("payment-reconciliation-");
        return scheduler;
    }

    @Scheduled(scheduler = "paymentReconciliationScheduler",
        initialDelayString = "${playslot.payment.razorpay.reconciliation-scheduling.delay-ms}",
        fixedDelayString = "${playslot.payment.razorpay.reconciliation-scheduling.delay-ms}")
    void reconcileDue() {
        reconciliation.reconcileDue();
    }
}
