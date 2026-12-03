package com.playslot.availability.application;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("playslot.slots.generation")
public record SlotGenerationSettings(@Min(1) @Max(31) int horizonDays,
                                     @Min(1) @Max(5) int maxAttempts,
                                     @Min(0) @Max(10000) long retryBackoffMs) {}
