package com.playslot;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.playslot.search.application.port.in.NearbyVenues;
import com.playslot.shared.api.ApiProblemException;
import com.playslot.shared.api.CursorPage;
import com.playslot.shared.api.CursorPageRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "playslot.booking.expiry.enabled=false",
    "playslot.mail.venue-decision-scheduling-enabled=false",
    "playslot.outbox.scheduling-enabled=false",
    "playslot.notification.scheduling-enabled=false",
    "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"
})
@Import(ApiConventionsTest.Fixtures.class)
class ApiConventionsTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.administration.application.port.out.SupportCaseStore supportCaseStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.administration.application.port.out.ActivityReportStore activityReportStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.notification.application.port.out.CustomerNotificationWork customerNotificationWork;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.notification.application.port.out.BusinessOutbox businessOutbox;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.notification.application.port.in.QueueVenueDecisionEmail venueDecisionEmails;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.in.ActiveCourtClaims activeCourtClaims;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.ReservationStore reservationStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.BookingReadStore bookingReadStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.OwnerDashboardStore ownerDashboardStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.administration.application.port.out.AdminDashboardStore adminDashboardStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.payment.application.port.out.PaymentHistoryStore paymentHistoryStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.CancellationStore cancellationStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.out.CheckoutQuotes checkoutQuotes;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.pricing.application.port.out.CourtRates courtRates;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.availability.application.port.out.SlotProjection slotProjection;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.search.application.port.in.NearbyVenues nearbyVenues;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.catalog.application.port.in.VenueScheduleCatalog venueScheduleCatalog;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.booking.application.port.in.CourtInventoryGates courtInventoryGates;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.venue.application.port.out.OnboardingStore onboardingStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.catalog.application.port.in.VenueReviewCatalog venueReviewCatalog;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.in.GrantPartnerRole grantPartnerRole;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.catalog.application.port.out.SportStore sportStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.ProfileStore profileStore;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.RecoveryStore recoveryStore;

    @org.springframework.test.context.DynamicPropertySource
    static void signingKey(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestSigningKey.configure(registry);
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.AuthenticationSessions sessions;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.playslot.identity.application.port.out.CustomerAccounts accounts;

    private static final String CORRELATION_HEADER = "X-Correlation-ID";
    private static final String CORRELATION_ID = "ac1d0210-1760-4e5c-92c4-555b88e6d7f5";
    private static final Instant AS_OF = Instant.parse("2030-01-01T05:00:00Z");

    @LocalServerPort
    private int port;

    @Autowired
    private Clock clock;

    @Test
    void paginatesWithBoundedDefaultsAndUtcMetadata() throws Exception {
        var result = get("/api/v1/test/page");

        assertThat(result.statusCode()).isEqualTo(200);
        assertThat(result.headers().firstValue(CORRELATION_HEADER)).contains(CORRELATION_ID);
        Map<String, Object> payload = JsonPath.parse(result.body()).read("$");
        assertThat(payload).containsEntry("items", List.of(20))
            .containsEntry("nextCursor", null)
            .containsEntry("asOf", "2030-01-01T05:00:00Z");
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);

        var custom = get("/api/v1/test/page?limit=100&cursor=opaque_1");
        assertThat(custom.statusCode()).isEqualTo(200);
        assertThat((Integer) JsonPath.read(custom.body(), "$.items[0]")).isEqualTo(100);
        assertThat((String) JsonPath.read(custom.body(), "$.nextCursor")).isEqualTo("opaque_1");
    }

    @Test
    void rejectsInvalidPaginationAndMethodParameters() throws Exception {
        var range = get("/api/v1/test/page?limit=101");
        assertProblem(range, 400, "VALIDATION_ERROR", CORRELATION_ID);
        assertThat((String) JsonPath.read(range.body(), "$.violations[0].field")).isEqualTo("limit");
        assertThat((String) JsonPath.read(range.body(), "$.violations[0].rule")).isEqualTo("Max");

        var typeMismatch = get("/api/v1/test/page?limit=secret-looking-input");
        assertProblem(typeMismatch, 400, "VALIDATION_ERROR", CORRELATION_ID);
        assertThat(typeMismatch.body()).doesNotContain("secret-looking-input");
        assertThat((String) JsonPath.read(typeMismatch.body(), "$.violations[0].field")).isEqualTo("limit");
        assertThat((String) JsonPath.read(typeMismatch.body(), "$.violations[0].rule")).isEqualTo("typeMismatch");

        var methodValidation = get("/api/v1/test/size?size=101");
        assertProblem(methodValidation, 400, "VALIDATION_ERROR", CORRELATION_ID);
        assertThat((String) JsonPath.read(methodValidation.body(), "$.violations[0].field")).isEqualTo("size");
        assertThat((String) JsonPath.read(methodValidation.body(), "$.violations[0].rule")).isEqualTo("Max");
    }

    @Test
    void returnsFieldViolationsWithoutRejectedInput() throws Exception {
        var result = postJson("/api/v1/test/timestamp", """
            {"name": " ", "startsAt": null}
            """);

        assertProblem(result, 400, "VALIDATION_ERROR", CORRELATION_ID);
        List<Map<String, String>> violations = JsonPath.read(result.body(), "$.violations");
        assertThat(violations).containsExactly(
            Map.of("field", "name", "rule", "NotBlank"),
            Map.of("field", "startsAt", "rule", "NotNull")
        );

        var malformed = postJson("/api/v1/test/timestamp", "{invalid-sensitive-payload");
        assertProblem(malformed, 400, "VALIDATION_ERROR", CORRELATION_ID);
        assertThat(malformed.body()).doesNotContain("invalid-sensitive-payload");
    }

    @Test
    void normalizesOffsetTimestampsToUtc() throws Exception {
        var result = postJson("/api/v1/test/timestamp", """
            {"name": "Example", "startsAt": "2030-01-01T10:30:00+05:30"}
            """);

        assertThat(result.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(result.body(), "$.asOf")).isEqualTo("2030-01-01T05:00:00Z");
    }

    @Test
    void preservesKnownProblemCodesAndRedactsUnexpectedFailures() throws Exception {
        var known = get("/api/v1/test/conflict");
        assertProblem(known, 409, "SLOT_UNAVAILABLE", CORRELATION_ID);
        assertThat((String) JsonPath.read(known.body(), "$.detail")).isEqualTo("The requested slot is unavailable.");

        var unknown = get("/api/v1/test/unexpected");
        assertProblem(unknown, 500, "INTERNAL_ERROR", CORRELATION_ID);
        assertThat(unknown.body()).doesNotContain("sensitive internal failure", "IllegalStateException");
    }

    @Test
    void preservesProtocolHeadersAndStandardizesNotFound() throws Exception {
        var wrongMethod = send(request("/api/v1/test/page").PUT(HttpRequest.BodyPublishers.noBody()));
        assertProblem(wrongMethod, 405, "METHOD_NOT_ALLOWED", CORRELATION_ID);
        assertThat(wrongMethod.headers().firstValue("Allow").orElseThrow()).contains("GET");

        var wrongContentType = send(request("/api/v1/test/timestamp")
            .header("Content-Type", "text/plain").POST(HttpRequest.BodyPublishers.ofString("text")));
        assertProblem(wrongContentType, 415, "UNSUPPORTED_MEDIA_TYPE", CORRELATION_ID);

        assertProblem(get("/api/v1/test/absent"), 404, "RESOURCE_NOT_FOUND", CORRELATION_ID);
    }

    @Test
    void usesProblemDetailsForSecurityDenials() throws Exception {
        var result = postJson("/api/v1/bookings", "{}");

        assertProblem(result, 401, "INVALID_ACCESS_TOKEN", CORRELATION_ID);
        assertThat(result.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        assertThat(result.headers().firstValue("Set-Cookie")).isEmpty();
        assertProblem(get("/actuator/info"), 403, "FORBIDDEN", CORRELATION_ID);
    }

    @Test
    void matchesDiscoveryAndProtectedReportResponsesToOpenApi() throws Exception {
        var venue = new NearbyVenues.Venue(UUID.randomUUID(), "Sample court", 125, null, 12.9, 77.5);
        var query = new NearbyVenues.Query(12.9, 77.5, 10000, null, 20, null);
        org.mockito.Mockito.when(nearbyVenues.find(query)).thenReturn(new NearbyVenues.Page(List.of(venue), null));

        var paths = OpenApiContractTest.object(OpenApiContractTest.specification().get("paths"));
        var discovery = OpenApiContractTest.object(OpenApiContractTest.object(paths.get("/discovery/venues")).get("get"));
        assertThat(discovery.get("security")).isEqualTo(List.of());
        var response = get("/api/v1/discovery/venues?latitude=12.9&longitude=77.5");
        assertDocumentedResponse(discovery, response, 200, "application/json");
        Map<String, Object> payload = JsonPath.parse(response.body()).read("$");
        assertThat(payload).containsOnlyKeys("items", "hasMore").containsEntry("hasMore", false);
        Map<String, Object> item = JsonPath.read(response.body(), "$.items[0]");
        assertThat(item).containsOnlyKeys("venueId", "name", "distanceMeters", "indicativePricePaise", "latitude", "longitude")
            .containsEntry("venueId", venue.venueId().toString()).containsEntry("indicativePricePaise", null);
        var invalid = get("/api/v1/discovery/venues?latitude=12.9&longitude=77.5&radiusMeters=50001");
        assertDocumentedResponse(discovery, invalid, 400, "application/problem+json");
        assertProblem(invalid, 400, "VALIDATION_ERROR", CORRELATION_ID);

        var reports = OpenApiContractTest.object(OpenApiContractTest.object(paths.get("/admin/reports/activity")).get("get"));
        assertThat(reports).doesNotContainKey("security");
        var anonymous = get("/api/v1/admin/reports/activity?from=2030-01-01&until=2030-01-02");
        assertDocumentedResponse(reports, anonymous, 401, "application/problem+json");
        assertProblem(anonymous, 401, "INVALID_ACCESS_TOKEN", CORRELATION_ID);
    }

    private static void assertDocumentedResponse(Map<String, Object> operation, HttpResponse<String> response,
                                                 int code, String mediaType) {
        assertThat(OpenApiContractTest.object(operation.get("responses"))).containsKey(Integer.toString(code));
        assertThat(response.statusCode()).isEqualTo(code);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith(mediaType);
    }

    @Test
    void replacesInvalidOrAbsentCorrelationIds() throws Exception {
        var invalid = send(HttpRequest.newBuilder(uri("/api/v1/test/conflict"))
            .header(CORRELATION_HEADER, "invalid-sensitive-id").GET());
        String traceId = invalid.headers().firstValue(CORRELATION_HEADER).orElseThrow();
        assertThat(UUID.fromString(traceId).toString()).isEqualTo(traceId);
        assertProblem(invalid, 409, "SLOT_UNAVAILABLE", traceId);
        assertThat(invalid.body()).doesNotContain("invalid-sensitive-id");

        var absent = send(HttpRequest.newBuilder(uri("/api/v1/test/conflict")).GET());
        String otherTraceId = absent.headers().firstValue(CORRELATION_HEADER).orElseThrow();
        assertThat(UUID.fromString(otherTraceId).toString()).isEqualTo(otherTraceId).isNotEqualTo(traceId);
        assertProblem(absent, 409, "SLOT_UNAVAILABLE", otherTraceId);
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return send(request(path).GET());
    }

    private HttpResponse<String> postJson(String path, String body) throws IOException, InterruptedException {
        return send(request(path).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(uri(path)).header(CORRELATION_HEADER, CORRELATION_ID);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code, String correlationId) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow())
            .startsWith("application/problem+json");
        assertThat(response.headers().firstValue(CORRELATION_HEADER)).contains(correlationId);
        Map<String, Object> body = JsonPath.parse(response.body()).read("$");
        assertThat(body).containsEntry("status", status)
            .containsEntry("code", code)
            .containsEntry("traceId", correlationId)
            .containsEntry("instance", "urn:uuid:" + correlationId);
        assertThat(body.getOrDefault("type", "about:blank")).isEqualTo("about:blank");
        assertThat(body.get("title")).isInstanceOf(String.class);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {

        @Bean
        TestController testController() {
            return new TestController();
        }

        @Bean
        @Order(0)
        SecurityFilterChain fixtureSecurity(HttpSecurity http) throws Exception {
            return http.securityMatcher("/api/v1/test/**")
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(registry -> registry.anyRequest().permitAll())
                .build();
        }
    }

    @TestComponent
    @RestController
    @RequestMapping("/api/v1/test")
    static class TestController {

        @GetMapping("/page")
        CursorPage<Integer> page(@Valid @ModelAttribute CursorPageRequest request) {
            return new CursorPage<>(List.of(request.limit()), request.cursor(), AS_OF);
        }

        @GetMapping("/size")
        int size(@RequestParam("size") @Max(100) int requestedLimit) {
            return requestedLimit;
        }

        @PostMapping("/timestamp")
        CursorPage<String> timestamp(@Valid @RequestBody TimestampRequest request) {
            return new CursorPage<>(List.of(request.name()), null, request.startsAt());
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ApiProblemException(HttpStatus.CONFLICT, "SLOT_UNAVAILABLE", "The requested slot is unavailable.");
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException("sensitive internal failure");
        }
    }

    record TimestampRequest(@NotBlank String name, @NotNull Instant startsAt) {}
}
