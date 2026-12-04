package com.playslot.booking.infrastructure;

import com.playslot.booking.application.port.in.ExpireBookingHolds;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "playslot.booking.expiry.enabled", havingValue = "true", matchIfMissing = true)
class BookingHoldExpiryJob {

    private static final Logger LOG = LoggerFactory.getLogger(BookingHoldExpiryJob.class);
    private final ExpireBookingHolds holds;
    private final MeterRegistry metrics;
    private final int batchSize;

    BookingHoldExpiryJob(ExpireBookingHolds holds, MeterRegistry metrics,
                         @Value("${playslot.booking.expiry.batch-size}") int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("Hold expiry batch size must be positive");
        }
        this.holds = holds;
        this.metrics = metrics;
        this.batchSize = batchSize;
    }

    @Scheduled(initialDelayString = "${playslot.booking.expiry.delay-ms}",
        fixedDelayString = "${playslot.booking.expiry.delay-ms}")
    void releaseExpiredHolds() {
        try {
            for (int released = 0; released < batchSize && holds.expireNext(); released++) {
                metrics.counter("playslot.booking.expiry.released").increment();
            }
        } catch (RuntimeException failure) {
            metrics.counter("playslot.booking.expiry.failures").increment();
            LOG.warn("Booking hold expiry run failed error={}", failure.getClass().getSimpleName());
        }
    }
}
