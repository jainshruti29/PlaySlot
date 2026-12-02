package com.playslot.search.infrastructure;

import java.net.URI;
import java.time.Duration;

import com.playslot.search.application.port.in.LocationProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
class LocationProviderConfiguration {

    @Bean
    LocationProvider locationProvider(
        @Value("${playslot.location.provider}") String provider,
        @Value("${playslot.location.mapbox-token}") String token,
        @Value("${playslot.location.timeout-ms}") int timeoutMs,
        ObjectMapper json
    ) {
        return switch (provider) {
            case "mock" -> new MockLocationProvider();
            case "mapbox" -> {
                if (token.isBlank() || timeoutMs < 1 || timeoutMs > 10_000) {
                    throw new IllegalArgumentException("Mapbox requires a token and timeout between 1 and 10000 ms");
                }
                yield new MapboxLocationProvider(URI.create("https://api.mapbox.com/search/geocode/v6/"),
                    token.strip(), Duration.ofMillis(timeoutMs), json);
            }
            default -> throw new IllegalArgumentException("Location provider must be mock or mapbox");
        };
    }
}
