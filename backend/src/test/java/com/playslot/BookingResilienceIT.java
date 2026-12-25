package com.playslot;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.playslot.availability.application.port.in.GenerateSlots;
import com.playslot.identity.application.port.out.AccessTokens;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@EnabledIfSystemProperty(named = "playslot.resilience", matches = "true")
class BookingResilienceIT {
    @Container
    static final PostgreSQLContainer DATABASE = restartableDatabase();

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
        .withExposedPorts(6379).waitingFor(Wait.forListeningPort());

    private static PostgreSQLContainer restartableDatabase() {
        var database = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
            .withStartupTimeout(Duration.ofMinutes(3));
        try (var port = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            // Preserve the JDBC address when Docker stops and starts the same container.
            database.setPortBindings(List.of("127.0.0.1:" + port.getLocalPort() + ":5432"));
            return database;
        } catch (IOException unavailable) {
            throw new IllegalStateException("Cannot allocate the PostgreSQL fixture port", unavailable);
        }
    }

    @Test
    void preservesReservationsAcrossRedisOutageAndDatabaseAndApplicationRestarts() throws Exception {
        var secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        var signingKey = Base64.getEncoder().encodeToString(secret);
        Fixture fixture;
        String firstToken;
        String secondToken;
        String losingQuote;
        String secondQuote;
        UUID firstBooking;
        UUID secondBooking;
        try (var client = HttpClient.newHttpClient()) {
            try (var app = start(signingKey)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                fixture = seed(app);
                var first = customer(app, "first");
                var second = customer(app, "second");
                firstToken = first;
                secondToken = second;
                var base = origin(app);
                var firstQuote = quote(client, base, first, fixture, fixture.firstSlot());
                losingQuote = quote(client, base, second, fixture, fixture.firstSlot());
                secondQuote = quote(client, base, second, fixture, fixture.secondSlot());
                var metrics = app.getBean(MeterRegistry.class);
                assertVisibleSlots(client, base, fixture, 2);
                assertVisibleSlots(client, base, fixture, 2);
                assertThat(cacheMetric(metrics, "hit")).as("Redis warm cache").isPositive();

                var redisDocker = REDIS.getDockerClient();
                redisDocker.pauseContainerCmd(REDIS.getContainerId()).exec();
                try {
                    assertVisibleSlots(client, base, fixture, 2);
                    assertThat(cacheMetric(metrics, "unavailable")).as("Redis timed out").isPositive();
                    firstBooking = bookingId(reserve(client, base, first, firstQuote, "original-hold"));
                    assertVisibleSlots(client, base, fixture, 1);
                    assertConflict(reserve(client, base, second, losingQuote, "overlap"));
                    assertThat(activeClaims(jdbc, fixture)).isEqualTo(1);
                } finally {
                    redisDocker.unpauseContainerCmd(REDIS.getContainerId()).exec();
                }
                long hitsBefore = cacheMetric(metrics, "hit");
                long cutoff = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                do {
                    assertVisibleSlots(client, base, fixture, 1);
                    if (cacheMetric(metrics, "hit") > hitsBefore) break;
                    Thread.sleep(200);
                } while (System.nanoTime() < cutoff);
                assertThat(cacheMetric(metrics, "hit")).as("Redis cache recovered").isGreaterThan(hitsBefore);

                // Hold a real write open when PostgreSQL stops. Recovery must discard it.
                var docker = DATABASE.getDockerClient();
                UUID unfinished = UUID.randomUUID();
                try (var pending = DriverManager.getConnection(DATABASE.getJdbcUrl(),
                    DATABASE.getUsername(), DATABASE.getPassword())) {
                    pending.setAutoCommit(false);
                    try (var statement = pending.prepareStatement("""
                        INSERT INTO booking.checkout_quotes (id, customer_id, operation_key, snapshot)
                        SELECT ?, customer_id, 'unfinished-restart-fixture', snapshot
                        FROM booking.checkout_quotes WHERE id = ?
                        """)) {
                        statement.setObject(1, unfinished);
                        statement.setObject(2, UUID.fromString(secondQuote));
                        assertThat(statement.executeUpdate()).isEqualTo(1);
                    }
                    docker.stopContainerCmd(DATABASE.getContainerId()).withTimeout(1).exec();
                    try {
                        var unavailable = reserve(client, base, second, secondQuote, "after-restart");
                        assertThat(unavailable.statusCode()).isEqualTo(503);
                        assertThat(JsonPath.<String>read(unavailable.body(), "$.code")).isEqualTo("DEPENDENCY_UNAVAILABLE");
                        assertThat(unavailable.headers().firstValue("WWW-Authenticate")).isEmpty();
                    } finally {
                        docker.startContainerCmd(DATABASE.getContainerId()).exec();
                    }
                }
                awaitDatabase(jdbc);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.checkout_quotes WHERE id = ?",
                    Integer.class, unfinished)).isZero();
                assertThat(activeClaims(jdbc, fixture)).isEqualTo(1);
                assertBookingStatus(client, base, first, firstBooking);
                secondBooking = bookingId(reserve(client, base, second, secondQuote, "after-restart"));
                assertThat(activeClaims(jdbc, fixture)).isEqualTo(2);
                System.out.println("RESILIENCE Redis fallback, Redis recovery and PostgreSQL recovery verified");
            }

            try (var restarted = start(signingKey)) {
                var base = origin(restarted);
                var jdbc = restarted.getBean(JdbcTemplate.class);
                assertBookingStatus(client, base, firstToken, firstBooking);
                assertBookingStatus(client, base, secondToken, secondBooking);
                assertThat(bookingId(reserve(client, base, secondToken, secondQuote, "after-restart")))
                    .isEqualTo(secondBooking);
                assertConflict(reserve(client, base, secondToken, losingQuote, "overlap-after-app-restart"));
                assertVisibleSlots(client, base, fixture, 0);
                assertThat(activeClaims(jdbc, fixture)).isEqualTo(2);
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM booking.court_claims a JOIN booking.court_claims b
                    ON a.court_id = b.court_id AND a.id < b.id AND a.starts_at < b.ends_at AND b.starts_at < a.ends_at
                    WHERE a.court_id = ? AND a.released_at IS NULL AND b.released_at IS NULL
                    """, Integer.class, fixture.court())).isZero();
                System.out.println("RESILIENCE Application restart preserved two holds and idempotent replay");
            }
        }
    }

    private static ConfigurableApplicationContext start(String secret) {
        String jdbcUrl = DATABASE.getJdbcUrl();
        String parameters = jdbcUrl + (jdbcUrl.contains("?") ? "&" : "?");
        var connection = parameters + "connectTimeout=2&socketTimeout=4";
        var migrations = parameters + "connectTimeout=5&socketTimeout=30";
        return new SpringApplicationBuilder(PlaySlotApplication.class).run(
            "--server.address=127.0.0.1", "--server.port=0", "--management.health.mail.enabled=false",
            "--spring.datasource.url=" + connection, "--spring.datasource.username=" + DATABASE.getUsername(),
            "--spring.datasource.password=" + DATABASE.getPassword(), "--spring.datasource.hikari.connection-timeout=2000",
            "--spring.flyway.url=" + migrations, "--spring.flyway.user=" + DATABASE.getUsername(),
            "--spring.flyway.password=" + DATABASE.getPassword(),
            "--PLAYSLOT_JWT_SECRET_BASE64=" + secret,
            "--playslot.slots.cache.enabled=true", "--playslot.slots.cache.host=" + REDIS.getHost(),
            "--playslot.slots.cache.port=" + REDIS.getMappedPort(6379), "--playslot.slots.cache.password=",
            "--playslot.slots.cache.timeout-ms=300", "--playslot.slots.cache.ttl-seconds=30",
            "--playslot.slots.cache.tls=false", "--playslot.slots.generation.enabled=false",
            "--playslot.booking.hold-duration=PT10M", "--playslot.booking.expiry.enabled=false",
            "--playslot.mail.venue-decision-scheduling-enabled=false", "--playslot.outbox.scheduling-enabled=false",
            "--playslot.notification.scheduling-enabled=false", "--playslot.payment.razorpay.enabled=false",
            "--playslot.payment.razorpay.webhook.enabled=false");
    }

    private static Fixture seed(ConfigurableApplicationContext app) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var venue = UUID.randomUUID();
        var court = UUID.randomUUID();
        var schedule = UUID.randomUUID();
        var date = LocalDate.now(ZoneOffset.UTC).plusDays(3);
        var sport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        jdbc.update("""
            INSERT INTO catalog.venues (id, name, address_line_1, locality, region, postal_code, country_code,
                location, time_zone, publication_state, approval_state, created_at, updated_at)
            VALUES (?, 'Resilience Venue', 'Court Road', 'Bengaluru', 'Test', '560001', 'IN',
                public.ST_SetSRID(public.ST_MakePoint(77.59, 12.97), 4326)::public.geography,
                'UTC', 'PUBLISHED', 'APPROVED', now(), now())
            """, venue);
        jdbc.update("INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at) VALUES (?, ?, 'Court', 'ACTIVE', now(), now())",
            court, venue);
        jdbc.update("INSERT INTO catalog.court_sports (court_id, sport_id) VALUES (?, ?)", court, sport);
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
        jdbc.update("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            VALUES (?, ?, 1, ?, 'UTC')
            """, schedule, venue, date);
        jdbc.update("""
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, ?, 480, 600)
            """, schedule, date.getDayOfWeek().getValue());
        jdbc.update("""
            INSERT INTO pricing.court_rate_revisions (id, court_id, sport_id, effective_from, duration_minutes, base_paise)
            VALUES (?, ?, ?, ?, 60, 25000)
            """, UUID.randomUUID(), court, sport, date);
        assertThat(app.getBean(GenerateSlots.class).generate(court, date).activated()).isEqualTo(2);
        var slots = jdbc.queryForList("SELECT id FROM availability.slots WHERE court_id = ? ORDER BY starts_at",
            UUID.class, court);
        return new Fixture(venue, court, sport, date, slots.getFirst(), slots.getLast());
    }

    private static String customer(ConfigurableApplicationContext app, String name) {
        var jdbc = app.getBean(JdbcTemplate.class);
        var actor = UUID.randomUUID();
        var session = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO identity.users (id, email_normalized, password_hash, status, created_at, updated_at)
            VALUES (?, ?, 'fixture-only', 'ACTIVE', now(), now())
            """, actor, name + "@example.test");
        jdbc.update("INSERT INTO identity.user_roles (user_id, role_code, created_at, updated_at) VALUES (?, 'CUSTOMER', now(), now())",
            actor);
        jdbc.update("""
            INSERT INTO identity.refresh_sessions (id, user_id, issued_at, idle_expires_at, absolute_expires_at)
            VALUES (?, ?, now(), now() + interval '1 hour', now() + interval '2 hours')
            """, session, actor);
        return app.getBean(AccessTokens.class).issue(actor, session, Instant.now());
    }

    private static void awaitDatabase(JdbcTemplate jdbc) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        while (true) {
            try {
                assertThat(jdbc.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
                return;
            } catch (org.springframework.dao.DataAccessException unavailable) {
                if (System.nanoTime() >= deadline) throw unavailable;
                Thread.sleep(250);
            }
        }
    }

    private static long cacheMetric(MeterRegistry metrics, String outcome) {
        var counter = metrics.find("playslot.slots.cache.reads").tag("outcome", outcome).counter();
        return counter == null ? 0 : (long) counter.count();
    }

    private static int activeClaims(JdbcTemplate jdbc, Fixture fixture) {
        return jdbc.queryForObject("SELECT count(*) FROM booking.court_claims WHERE court_id = ? AND released_at IS NULL",
            Integer.class, fixture.court());
    }

    private static void assertVisibleSlots(HttpClient client, String origin, Fixture fixture, int count) throws Exception {
        var response = send(client, request(origin, "/api/v1/venues/" + fixture.venue()
            + "/availability?date=" + fixture.date() + "&sportId=" + fixture.sport()).GET());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<java.util.List<?>>read(response.body(), "$.courts[*].slots[*]")).hasSize(count);
    }

    private static void assertBookingStatus(HttpClient client, String origin, String token, UUID id) throws Exception {
        var response = send(client, request(origin, "/api/v1/bookings/" + id)
            .header("Authorization", "Bearer " + token).GET());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("PENDING_PAYMENT");
    }

    private static String quote(HttpClient client, String origin, String token, Fixture fixture, UUID slot) throws Exception {
        var response = post(client, origin, "/api/v1/booking-quotes", token, UUID.randomUUID().toString(), """
            {"courtId":"%s","sportId":"%s","slotIds":["%s"]}
            """.formatted(fixture.court(), fixture.sport(), slot));
        assertThat(response.statusCode()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.quoteId");
    }

    private static HttpResponse<String> reserve(HttpClient client, String origin, String token, String quote, String key)
        throws Exception {
        return post(client, origin, "/api/v1/bookings", token, key, "{\"quoteId\":\"" + quote + "\"}");
    }

    private static UUID bookingId(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(201);
        return UUID.fromString(JsonPath.read(response.body(), "$.bookingId"));
    }

    private static void assertConflict(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("SLOT_UNAVAILABLE");
    }

    private static String origin(ConfigurableApplicationContext app) {
        return "http://127.0.0.1:" + ((WebServerApplicationContext) app).getWebServer().getPort();
    }

    private static HttpResponse<String> post(HttpClient client, String origin, String path, String token, String key,
                                             String body) throws Exception {
        return send(client, request(origin, path).header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", key).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static HttpRequest.Builder request(String origin, String path) {
        return HttpRequest.newBuilder(URI.create(origin + path)).timeout(Duration.ofSeconds(15));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Fixture(UUID venue, UUID court, UUID sport, LocalDate date, UUID firstSlot, UUID secondSlot) {}
}
