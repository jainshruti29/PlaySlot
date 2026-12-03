package com.playslot.availability.infrastructure;

import com.playslot.availability.application.SlotGenerationSettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SlotGenerationSettings.class)
class SlotGenerationConfiguration {}
