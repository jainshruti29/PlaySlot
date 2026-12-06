package com.playslot.notification.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.playslot.notification.application.port.in.DispatchCustomerNotifications;
import com.playslot.notification.application.port.out.CustomerNotificationWork;
import com.playslot.notification.application.port.out.CustomerNotificationWork.Delivery;
import com.playslot.notification.application.port.out.CustomerNotificationWork.Outcome;
import com.playslot.notification.application.port.out.NotificationChannel;
import com.playslot.notification.application.port.out.NotificationChannel.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class SendCustomerNotifications implements DispatchCustomerNotifications {
    private static final Logger LOG = LoggerFactory.getLogger(SendCustomerNotifications.class);
    private static final int MAX_ATTEMPTS = 5;
    private final CustomerNotificationWork work;
    private final NotificationTemplates templates;
    private final Map<Channel, NotificationChannel> providers = new EnumMap<>(Channel.class);

    SendCustomerNotifications(CustomerNotificationWork work, NotificationTemplates templates,
                              List<NotificationChannel> providers) {
        this.work = work;
        this.templates = templates;
        for (var provider : providers) {
            if (this.providers.putIfAbsent(provider.channel(), provider) != null) {
                throw new IllegalArgumentException("Multiple providers configured for " + provider.channel());
            }
        }
    }

    @Override
    public void dispatchDue() {
        for (var delivery : work.claimDue()) {
            if (Thread.currentThread().isInterrupted()) return;
            work.finish(delivery, deliver(delivery));
        }
    }

    private Outcome deliver(Delivery delivery) {
        if (delivery.destination() == null) return Outcome.SKIPPED;
        var provider = providers.get(delivery.channel());
        if (provider == null || delivery.attempts() > MAX_ATTEMPTS) {
            warn(delivery);
            return Outcome.FAILED;
        }
        try {
            provider.send(templates.render(delivery));
            return Outcome.SENT;
        } catch (NotificationChannel.Unavailable unavailable) {
            warn(delivery);
            return delivery.attempts() >= MAX_ATTEMPTS ? Outcome.FAILED : Outcome.PENDING;
        } catch (IllegalArgumentException invalidMessage) {
            warn(delivery);
            return Outcome.FAILED;
        }
    }

    private static void warn(Delivery delivery) {
        LOG.warn("Customer notification could not be sent deliveryId={} channel={} attempts={}",
            delivery.id(), delivery.channel(), delivery.attempts());
    }
}
