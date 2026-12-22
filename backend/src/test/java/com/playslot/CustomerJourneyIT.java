package com.playslot;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import com.playslot.availability.application.port.in.GenerateSlots;
import com.playslot.payment.application.port.out.CaptureLookup;
import com.playslot.payment.application.port.out.OrderProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "playslot.e2e", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "management.health.mail.enabled=false",
    "playslot.booking.expiry.enabled=false",
    "playslot.slots.generation.enabled=true",
    "playslot.slots.generation.horizon-days=5",
    "playslot.slots.generation.initial-delay-ms=2500",
    "playslot.slots.generation.delay-ms=2500",
    "playslot.outbox.scheduling-enabled=false",
    "playslot.notification.scheduling-enabled=false",
    "playslot.mail.venue-decision-scheduling-enabled=false",
    "playslot.payment.razorpay.enabled=true",
    "playslot.payment.razorpay.key-id=rzp_test_fixture",
    "playslot.payment.razorpay.key-secret=fixture-only",
    "playslot.payment.razorpay.webhook.enabled=true",
    "playslot.payment.razorpay.webhook.account-id=acc_fixture",
    "playslot.payment.razorpay.capture-scheduling.delay-ms=300",
    "playslot.payment.razorpay.refund-scheduling.enabled=false",
    "playslot.payment.razorpay.reconciliation-scheduling.delay-ms=3600000"
})
@Testcontainers
class CustomerJourneyIT {
    private static final String WEBHOOK_SECRET = UUID.randomUUID().toString();

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
        DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
        .withStartupTimeout(Duration.ofMinutes(3));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        TestSigningKey.configure(properties);
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
        properties.add("playslot.payment.razorpay.webhook.secret", () -> WEBHOOK_SECRET);
    }

    @LocalServerPort private int backendPort;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private GenerateSlots generator;

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void verifiesCustomerOwnerAndAdministratorBrowserJourneys() throws Exception {
        var date = LocalDate.now(ZoneOffset.UTC).plusDays(3);
        var court = seedVenue(date);
        var backend = "http://127.0.0.1:" + backendPort;
        var admin = fixtureAccount(backend, "ADMIN");
        jdbc.update("INSERT INTO venue.onboarding_reviewers (user_id) VALUES (?)", admin.id());
        var otherOwner = fixtureAccount(backend, "PARTNER");
        jdbc.update("""
            INSERT INTO venue.owner_applications (user_id, status, submitted_at, decided_at, decided_by)
            VALUES (?, 'APPROVED', now(), now(), ?)
            """, otherOwner.id(), admin.id());
        jdbc.update("""
            INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
            SELECT venue_id, ?, 'OWNER', now(), now() FROM catalog.courts WHERE id = ?
            """, otherOwner.id(), court);
        verifyFixtureLogin(backend, otherOwner);
        var frontend = Path.of(System.getenv().getOrDefault("PLAYSLOT_E2E_FRONTEND", "../frontend")).toAbsolutePath();
        var browserLog = Files.createDirectories(Path.of("target")).toAbsolutePath().resolve("playslot-playwright.log");
        var browser = new ProcessBuilder("node", "node_modules/@playwright/test/cli.js", "test",
            "--config", "playwright.config.mjs")
            .directory(frontend.toFile()).redirectErrorStream(true).redirectOutput(browserLog.toFile());
        try (var port = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            browser.environment().put("PLAYSLOT_E2E_PORT", Integer.toString(port.getLocalPort()));
        }
        browser.environment().put("BACKEND_PROXY_TARGET", backend);
        browser.environment().put("PLAYSLOT_E2E_DATE", date.toString());
        browser.environment().put("PLAYSLOT_E2E_WEBHOOK_SECRET", WEBHOOK_SECRET);
        browser.environment().put("PLAYSLOT_E2E_ADMIN_EMAIL", admin.email());
        browser.environment().put("PLAYSLOT_E2E_ADMIN_PASSWORD", admin.password());
        browser.environment().put("PLAYSLOT_E2E_OTHER_EMAIL", otherOwner.email());
        browser.environment().put("PLAYSLOT_E2E_OTHER_PASSWORD", otherOwner.password());

        var process = browser.start();
        try {
            // Allow the web server and all three sequential cases to finish within their own deadlines.
            assertThat(process.waitFor(840, TimeUnit.SECONDS)).as("Playwright must finish. See %s", browserLog).isTrue();
            assertThat(process.exitValue()).as("Playwright exit status. See %s", browserLog).isZero();
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
        assertThat(jdbc.queryForList("SELECT status FROM booking.bookings WHERE court_id = ?", String.class, court))
            .containsExactly("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.court_claims WHERE court_id = ? AND released_at IS NULL",
            Integer.class, court)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment.payment_attempts WHERE status = 'CAPTURED'",
            Integer.class)).isEqualTo(1);
    }

    private record Account(UUID id, String email, String password) {}

    private void verifyFixtureLogin(String backend, Account account) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(backend + "/api/v1/auth/login"))
            .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""
                {"email":"%s","password":"%s"}
                """.formatted(account.email(), account.password()))).build();
        try (var client = HttpClient.newHttpClient()) {
            var login = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(login.statusCode()).as("fixture login before launching the browser").isEqualTo(200);
            String token = JsonPath.read(login.body(), "$.accessToken");
            var profile = HttpRequest.newBuilder(URI.create(backend + "/api/v1/me"))
                .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + token).build();
            assertThat(client.send(profile, HttpResponse.BodyHandlers.discarding()).statusCode())
                .as("fixture authenticated profile before launching the browser").isEqualTo(200);
        }
    }

    private Account fixtureAccount(String backend, String role) throws Exception {
        var email = "fixture-" + UUID.randomUUID() + "@example.test";
        var password = "fixture-" + UUID.randomUUID();
        var request = HttpRequest.newBuilder(URI.create(backend + "/api/v1/auth/register"))
            .timeout(Duration.ofSeconds(45)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""
                {"email":"%s","password":"%s"}
                """.formatted(email, password))).build();
        try (var client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(202);
        }
        var user = jdbc.queryForObject("SELECT id FROM identity.users WHERE email_normalized = ?", UUID.class, email);
        jdbc.update("""
            INSERT INTO identity.user_roles (user_id, role_code, created_at, updated_at)
            VALUES (?, ?, now(), now())
            """, user, role);
        return new Account(user, email, password);
    }

    private UUID seedVenue(LocalDate date) {
        var venue = UUID.randomUUID();
        var court = UUID.randomUUID();
        var sport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        var start = date.atTime(10, 0).atOffset(ZoneOffset.UTC);
        jdbc.update("""
            INSERT INTO catalog.venues (id, name, address_line_1, locality, region, postal_code, country_code,
                location, time_zone, publication_state, approval_state, created_at, updated_at)
            VALUES (?, 'Playwright Tennis Centre', '1 Court Road', 'Bengaluru', 'Karnataka', '560001', 'IN',
                public.ST_SetSRID(public.ST_MakePoint(77.5946, 12.9716), 4326)::public.geography,
                'UTC', 'PUBLISHED', 'APPROVED', now(), now())
            """, venue);
        jdbc.update("""
            INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at)
            VALUES (?, ?, 'Centre Court', 'ACTIVE', now(), now())
            """, court, venue);
        jdbc.update("INSERT INTO catalog.court_sports (court_id, sport_id) VALUES (?, ?)", court, sport);
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
        var schedule = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            VALUES (?, ?, 1, ?, 'UTC')
            """, schedule, venue, date);
        jdbc.update("""
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, ?, 600, 660)
            """, schedule, date.getDayOfWeek().getValue());
        jdbc.update("""
            INSERT INTO availability.court_slot_grids (court_id, effective_from, duration_minutes) VALUES (?, ?, 60)
            """, court, date);
        assertThat(generator.generate(court, date).activated()).isEqualTo(1);
        jdbc.update("""
            INSERT INTO pricing.court_rate_revisions
                (id, court_id, sport_id, effective_from, duration_minutes, base_paise)
            VALUES (?, ?, ?, ?, 60, 15000)
            """, UUID.randomUUID(), court, sport, date);
        jdbc.update("""
            INSERT INTO search.indicative_offers (court_id, sport_id, starts_at, price_paise, fresh_until)
            VALUES (?, ?, ?, 15000, now() + interval '1 day')
            """, court, sport, start);
        return court;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProviderConfiguration {
        @Bean
        @Primary
        TestProvider checkoutTestProvider() {
            return new TestProvider();
        }
    }

    static final class TestProvider implements OrderProvider, CaptureLookup {
        private final ConcurrentHashMap<String, Verified> captures = new ConcurrentHashMap<>();

        @Override
        public String publicKey() { return "rzp_test_fixture"; }

        @Override
        public Created create(UUID operationId, long amountPaise, String currency) {
            var suffix = operationId.toString().replace("-", "");
            var orderId = "order_" + suffix;
            var paymentId = "pay_" + suffix;
            captures.putIfAbsent(paymentId, new Verified(paymentId, orderId, amountPaise, currency, 0));
            return new Created(orderId, amountPaise, currency, operationId.toString());
        }

        @Override
        public Optional<Verified> fetchCapture(String paymentId, String orderId) {
            return paymentId == null ? Optional.empty() : Optional.ofNullable(captures.get(paymentId))
                .filter(capture -> capture.orderId().equals(orderId));
        }
    }
}
