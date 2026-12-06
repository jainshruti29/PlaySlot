package com.playslot.notification.infrastructure;

import com.playslot.notification.application.port.in.PublishBusinessEvents;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "playslot.outbox.scheduling-enabled", havingValue = "true")
class BusinessOutboxScheduler {
    private final PublishBusinessEvents publisher;

    BusinessOutboxScheduler(PublishBusinessEvents publisher) {
        this.publisher = publisher;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler businessOutboxTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("business-outbox-");
        return scheduler;
    }

    @Scheduled(scheduler = "businessOutboxTaskScheduler", initialDelay = 2000, fixedDelay = 2000)
    void publish() {
        publisher.publishDue();
    }
}
