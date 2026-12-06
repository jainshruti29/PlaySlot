package com.playslot.notification.infrastructure;

import com.playslot.notification.application.port.in.DispatchCustomerNotifications;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "playslot.notification.scheduling-enabled", havingValue = "true")
class CustomerNotificationScheduler {
    private final DispatchCustomerNotifications notifications;

    CustomerNotificationScheduler(DispatchCustomerNotifications notifications) {
        this.notifications = notifications;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler customerNotificationTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("customer-notification-");
        return scheduler;
    }

    @Scheduled(scheduler = "customerNotificationTaskScheduler", initialDelay = 5000, fixedDelay = 5000)
    void dispatch() {
        notifications.dispatchDue();
    }
}
