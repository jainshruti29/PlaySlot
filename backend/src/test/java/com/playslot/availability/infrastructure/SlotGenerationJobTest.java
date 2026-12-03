package com.playslot.availability.infrastructure;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.SlotGenerationSettings;
import com.playslot.availability.application.port.in.GenerateSlots;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SlotGenerationJobTest {

    private static final String METRIC = "playslot.slots.generation.";
    private final GenerateSlots generator = mock(GenerateSlots.class);
    private final PostgresSlotGenerationLock lock = mock(PostgresSlotGenerationLock.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final SlotGenerationJob job = new SlotGenerationJob(generator, lock,
        new SlotGenerationSettings(3, 3, 0), metrics);

    @Test
    void retriesTransientFailuresWithinTheConfiguredHorizonAndContinuesPastPermanentFailures() {
        UUID court = UUID.randomUUID();
        LocalDate start = LocalDate.of(2030, 1, 1);
        when(lock.runIfAcquired(any())).thenAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return true;
        });
        when(generator.targets()).thenReturn(List.of(new GenerateSlots.Target(court, start)));
        when(generator.generate(court, start)).thenThrow(new TransientDataAccessResourceException("fixture"))
            .thenReturn(new GenerateSlots.Result(2, 1));
        when(generator.generate(court, start.plusDays(1))).thenThrow(new IllegalArgumentException("fixture"));
        when(generator.generate(court, start.plusDays(2)))
            .thenThrow(new TransientDataAccessResourceException("persistent fixture"));

        job.refreshHorizon();

        verify(generator, times(2)).generate(court, start);
        verify(generator).generate(court, start.plusDays(1));
        verify(generator, times(3)).generate(court, start.plusDays(2));
        assertThat(metrics.get(METRIC + "retries").counter().count()).isEqualTo(3);
        assertThat(metrics.get(METRIC + "days").tag("outcome", "failed").counter().count()).isEqualTo(2);
        assertThat(metrics.get(METRIC + "slots").tag("change", "activated").counter().count()).isEqualTo(2);
        assertThat(metrics.get(METRIC + "slots").tag("change", "withdrawn").counter().count()).isEqualTo(1);
        assertThat(metrics.get(METRIC + "duration").tag("outcome", "partial").timer().count()).isEqualTo(1);
    }

    @Test
    void recordsASkippedRunWithoutGeneratingWhenAnotherReplicaHasTheLock() {
        when(lock.runIfAcquired(any())).thenReturn(false);

        job.refreshHorizon();

        verifyNoInteractions(generator);
        assertThat(metrics.get(METRIC + "runs").tag("outcome", "skipped").counter().count()).isEqualTo(1);
    }
}
