package com.playslot.payment.infrastructure;

import com.playslot.payment.application.port.in.ProcessPaymentCaptures;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = {"playslot.payment.razorpay.enabled", "playslot.payment.razorpay.webhook.enabled",
    "playslot.payment.razorpay.capture-scheduling.enabled"}, havingValue = "true")
class CaptureVerificationJob {
    private final ProcessPaymentCaptures captures;

    CaptureVerificationJob(ProcessPaymentCaptures captures) {
        this.captures = captures;
    }

    @Scheduled(initialDelayString = "${playslot.payment.razorpay.capture-scheduling.delay-ms}",
        fixedDelayString = "${playslot.payment.razorpay.capture-scheduling.delay-ms}")
    void verifyCaptures() {
        captures.processDue();
    }
}
