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
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class SendCustomerNotifications implements DispatchCustomerNotifications {
    private static final Logger LOG = LoggerFactory.getLogger(SendCustomerNotifications.class);
    private static final int MAX_ATTEMPTS = 5;
    private static final int BATCH_SIZE = 8;
    private final CustomerNotificationWork work;
    private final NotificationTemplates templates;
    private final Map<Channel, NotificationChannel> providers = new EnumMap<>(Channel.class);
    private final MeterRegistry metrics;

    SendCustomerNotifications(CustomerNotificationWork work, NotificationTemplates templates,
                              List<NotificationChannel> providers, MeterRegistry metrics) {
        this.work = work;
        this.templates = templates;
        this.metrics = metrics;
        for (var provider : providers) {
            if (this.providers.putIfAbsent(provider.channel(), provider) != null) {
                throw new IllegalArgumentException("Multiple providers configured for " + provider.channel());
            }
        }
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public void dispatchDue() {
        for (int index = 0; index < BATCH_SIZE && !Thread.currentThread().isInterrupted(); index++) {
            Delivery delivery;
            try {
                var pending = work.claimNext();
                if (pending.isEmpty()) return;
                delivery = pending.get();
            } catch (DataAccessException failure) {
                workerError("claim");
                return;
            }
            var result = deliver(delivery);
            try {
                if (!work.finish(delivery, result.outcome())) {
                    workerError("stale_lease");
                    continue;
                }
            } catch (DataAccessException failure) {
                workerError("finish");
                return;
            }
            metrics.counter("playslot.notification.deliveries", "channel", delivery.channel().name(),
                "outcome", result.outcome().name(), "reason", result.reason().name()).increment();
            if (result.outcome() == Outcome.PENDING || result.outcome() == Outcome.FAILED) {
                LOG.warn("Customer notification delivery unsuccessful deliveryId={} channel={} attempts={} reason={}",
                    delivery.id(), delivery.channel(), delivery.attempts(), result.reason());
            }
        }
    }

    private Result deliver(Delivery delivery) {
        if (delivery.destination() == null) return new Result(Outcome.SKIPPED, Reason.NOT_ELIGIBLE);
        var provider = providers.get(delivery.channel());
        if (provider == null) return new Result(Outcome.FAILED, Reason.PROVIDER_MISSING);
        if (delivery.attempts() > MAX_ATTEMPTS) return new Result(Outcome.FAILED, Reason.LEASE_EXHAUSTED);
        try {
            provider.send(templates.render(delivery));
            return new Result(Outcome.SENT, Reason.DELIVERED);
        } catch (NotificationChannel.Unavailable unavailable) {
            return retry(delivery, Reason.PROVIDER_UNAVAILABLE);
        } catch (IllegalArgumentException invalidMessage) {
            return new Result(Outcome.FAILED, Reason.INVALID_MESSAGE);
        } catch (RuntimeException unexpected) {
            return retry(delivery, Reason.UNEXPECTED);
        }
    }

    private static Result retry(Delivery delivery, Reason reason) {
        return new Result(delivery.attempts() >= MAX_ATTEMPTS ? Outcome.FAILED : Outcome.PENDING, reason);
    }

    private void workerError(String phase) {
        metrics.counter("playslot.notification.worker.errors", "phase", phase).increment();
        LOG.warn("Customer notification worker could not complete phase={}", phase);
    }

    private enum Reason {
        DELIVERED, NOT_ELIGIBLE, PROVIDER_MISSING, PROVIDER_UNAVAILABLE, LEASE_EXHAUSTED, INVALID_MESSAGE, UNEXPECTED
    }

    private record Result(Outcome outcome, Reason reason) {}
}
