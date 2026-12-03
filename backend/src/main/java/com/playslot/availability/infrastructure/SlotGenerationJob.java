package com.playslot.availability.infrastructure;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;

import com.playslot.availability.application.SlotGenerationSettings;
import com.playslot.availability.application.port.in.GenerateSlots;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "playslot.slots.generation.enabled", havingValue = "true")
class SlotGenerationJob {

    private static final Logger LOG = LoggerFactory.getLogger(SlotGenerationJob.class);
    private static final String PREFIX = "playslot.slots.generation.";
    private final GenerateSlots generator;
    private final PostgresSlotGenerationLock lock;
    private final SlotGenerationSettings settings;
    private final MeterRegistry metrics;

    SlotGenerationJob(GenerateSlots generator, PostgresSlotGenerationLock lock, SlotGenerationSettings settings,
                      MeterRegistry metrics) {
        this.generator = generator;
        this.lock = lock;
        this.settings = settings;
        this.metrics = metrics;
    }

    @Scheduled(initialDelayString = "${playslot.slots.generation.initial-delay-ms}",
        fixedDelayString = "${playslot.slots.generation.delay-ms}")
    void refreshHorizon() {
        var timer = Timer.start(metrics);
        var run = new Run();
        String outcome = "failed";
        try {
            if (!lock.runIfAcquired(() -> generateHorizon(run))) {
                outcome = "skipped";
            } else {
                outcome = run.failed == 0 ? "completed" : run.succeeded == 0 ? "failed" : "partial";
            }
        } catch (RuntimeException failure) {
            LOG.warn("Slot generation run failed error={}", failure.getClass().getSimpleName());
        } finally {
            metrics.counter(PREFIX + "runs", "outcome", outcome).increment();
            timer.stop(metrics.timer(PREFIX + "duration", "outcome", outcome));
        }
    }

    private void generateHorizon(Run run) {
        for (var target : generator.targets()) {
            for (int offset = 0; offset < settings.horizonDays(); offset++) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IllegalStateException("Slot generation interrupted");
                }
                var date = target.firstDate().plusDays(offset);
                if (generateDay(target.courtId(), date)) {
                    run.succeeded++;
                } else {
                    run.failed++;
                }
            }
        }
    }

    private boolean generateDay(UUID court, LocalDate date) {
        for (int attempt = 1; ; attempt++) {
            try {
                var result = generator.generate(court, date);
                metrics.counter(PREFIX + "days", "outcome", "completed").increment();
                metrics.counter(PREFIX + "slots", "change", "activated").increment(result.activated());
                metrics.counter(PREFIX + "slots", "change", "withdrawn").increment(result.withdrawn());
                return true;
            } catch (RuntimeException failure) {
                if (attempt >= settings.maxAttempts() || !isTransient(failure)) {
                    metrics.counter(PREFIX + "days", "outcome", "failed").increment();
                    LOG.warn("Slot generation failed courtId={} date={} attempts={} error={}", court, date, attempt,
                        failure.getClass().getSimpleName());
                    return false;
                }
                metrics.counter(PREFIX + "retries").increment();
                try {
                    Thread.sleep(settings.retryBackoffMs() * (1L << (attempt - 1)));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    metrics.counter(PREFIX + "days", "outcome", "failed").increment();
                    throw new IllegalStateException("Slot generation retry interrupted", interrupted);
                }
            }
        }
    }

    private static boolean isTransient(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TransientDataAccessException || cause instanceof RecoverableDataAccessException) {
                return true;
            }
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (state.startsWith("08") || "40001".equals(state) || "40P01".equals(state) || "55P03".equals(state)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final class Run {
        int succeeded;
        int failed;
    }
}
