package com.playslot.notification.infrastructure;

import com.playslot.notification.application.port.in.DispatchVenueDecisionEmails;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "playslot.mail.venue-decision-scheduling-enabled", havingValue = "true")
class VenueDecisionEmailScheduler {
    private final DispatchVenueDecisionEmails emails;

    VenueDecisionEmailScheduler(DispatchVenueDecisionEmails emails) {
        this.emails = emails;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler venueDecisionMailScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("venue-decision-mail-");
        return scheduler;
    }

    @Scheduled(scheduler = "venueDecisionMailScheduler", initialDelay = 5000, fixedDelay = 5000)
    void dispatch() {
        emails.dispatchOne();
    }
}
