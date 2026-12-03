package com.playslot.availability.infrastructure;

import com.playslot.availability.application.port.in.GenerateSlots;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "playslot.slots.generation.enabled", havingValue = "true")
class SlotGenerationJob {

    private static final Logger LOG = LoggerFactory.getLogger(SlotGenerationJob.class);
    private final GenerateSlots generator;

    SlotGenerationJob(GenerateSlots generator) {
        this.generator = generator;
    }

    @Scheduled(initialDelayString = "${playslot.slots.generation.initial-delay-ms}",
        fixedDelayString = "${playslot.slots.generation.delay-ms}")
    void refreshHorizon() {
        for (var target : generator.targets()) {
            for (int offset = 0; offset < GenerateSlots.HORIZON_DAYS; offset++) {
                var date = target.firstDate().plusDays(offset);
                try {
                    generator.generate(target.courtId(), date);
                } catch (RuntimeException failure) {
                    LOG.warn("Slot generation failed courtId={} date={} error={}", target.courtId(), date,
                        failure.getClass().getSimpleName());
                }
            }
        }
    }
}
