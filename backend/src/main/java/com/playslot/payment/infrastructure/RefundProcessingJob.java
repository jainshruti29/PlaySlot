package com.playslot.payment.infrastructure;

import com.playslot.payment.application.port.in.ProcessRefunds;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = {"playslot.payment.razorpay.enabled", "playslot.payment.razorpay.refund-scheduling.enabled"},
    havingValue = "true")
class RefundProcessingJob {
    private final ProcessRefunds refunds;

    RefundProcessingJob(ProcessRefunds refunds) {
        this.refunds = refunds;
    }

    @Scheduled(initialDelayString = "${playslot.payment.razorpay.refund-scheduling.delay-ms}",
        fixedDelayString = "${playslot.payment.razorpay.refund-scheduling.delay-ms}")
    void processDue() {
        refunds.processDue();
    }
}
