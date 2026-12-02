package com.playslot.search.infrastructure;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.playslot.search.application.port.in.LocationProvider.AddressQuery;
import com.playslot.search.application.port.in.LocationProvider.Coordinates;
import com.playslot.search.application.port.in.LocationProvider.Failure;
import com.playslot.search.application.port.in.LocationProvider.LookupException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MapboxLocationProviderTest {

    private static final String PLACE = """
        {"features":[{"geometry":{"coordinates":[77.59,12.97]},
            "properties":{"full_address":"Bengaluru, India"}}]}
        """;

    private final AtomicReference<URI> received = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String body = PLACE;
    private volatile boolean stall;
    private HttpServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search/geocode/v6/", exchange -> {
            try (exchange) {
                received.set(exchange.getRequestURI());
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                if (stall) {
                    try {
                        Thread.sleep(4000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void encodesForwardAndReverseRequestsAndReadsLongitudeFirst() {
        var provider = provider(Duration.ofSeconds(5));
        var place = provider.geocode(new AddressQuery("MG Road & Courts")).orElseThrow();
        assertThat(place.label()).isEqualTo("Bengaluru, India");
        assertThat(place.coordinates()).isEqualTo(new Coordinates(12.97, 77.59));
        assertThat(received.get().getPath()).endsWith("/forward");
        assertThat(received.get().getRawQuery()).contains("q=MG%20Road%20%26%20Courts", "autocomplete=false");
        assertThat(provider.reverseGeocode(place.coordinates())).contains(place);
        assertThat(received.get().getPath()).endsWith("/reverse");
        assertThat(received.get().getRawQuery()).contains("longitude=77.59&latitude=12.97");
        assertThat(provider.mapLink(place.coordinates()).toString()).doesNotContain("access_token");
    }

    @Test
    void distinguishesNoMatchInvalidLocationQuotaAndUpstreamFailure() {
        var provider = provider(Duration.ofSeconds(5));
        var query = new AddressQuery("Bengaluru");
        body = """
            {"features":[]}
            """;
        assertThat(provider.geocode(query)).isEmpty();
        status = 422;
        assertFailure(provider, query, Failure.INVALID_LOCATION);
        status = 429;
        assertFailure(provider, query, Failure.QUOTA_EXCEEDED);
        status = 503;
        assertFailure(provider, query, Failure.UNAVAILABLE);
        status = 200;
        body = """
            {"features":[{"geometry":{"coordinates":[300,12.97]},"properties":{"name":"Invalid"}}]}
            """;
        assertFailure(provider, query, Failure.UNAVAILABLE);
    }

    @Test
    void boundsTheWaitForAStalledResponseBody() {
        stall = true;
        assertFailure(provider(Duration.ofSeconds(1)), new AddressQuery("Bengaluru"), Failure.TIMEOUT);
    }

    @Test
    void rejectsInvalidInputsBeforeSendingRequests() {
        assertThatThrownBy(() -> new AddressQuery("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AddressQuery("One; Two")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Coordinates(12.97, Double.NaN)).isInstanceOf(IllegalArgumentException.class);
        assertThat(received.get()).isNull();
    }

    private MapboxLocationProvider provider(Duration timeout) {
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/search/geocode/v6/");
        return new MapboxLocationProvider(endpoint, "test-placeholder", timeout, new ObjectMapper());
    }

    private void assertFailure(MapboxLocationProvider provider, AddressQuery query, Failure failure) {
        assertThatThrownBy(() -> provider.geocode(query)).isInstanceOfSatisfying(LookupException.class, e -> {
            assertThat(e.failure()).isEqualTo(failure);
            assertThat(e.getMessage()).doesNotContain("test-placeholder", query.text());
            assertThat(e.getCause()).isNull();
        });
    }
}
