package com.playslot;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import com.playslot.identity.application.port.out.AccessTokens;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "playslot.performance", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "management.health.mail.enabled=false",
    "playslot.booking.expiry.enabled=false",
    "playslot.slots.cache.enabled=false",
    "playslot.slots.generation.enabled=false",
    "playslot.mail.venue-decision-scheduling-enabled=false",
    "playslot.outbox.scheduling-enabled=false",
    "playslot.notification.scheduling-enabled=false",
    "playslot.booking.hold-duration=PT20M",
    "spring.datasource.hikari.maximum-pool-size=10",
    "spring.datasource.hikari.connection-init-sql=SET TIME ZONE 'UTC'; SET application_name = 'playslot-perf'"
})
@Testcontainers
class PerformanceBaselineIT {
    private static final int CONCURRENCY = 8;
    private static final int HOT_ROUNDS = 12;
    private static final int READ_REQUESTS = 96;

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
        DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
        .withCommand("postgres", "-c", "shared_preload_libraries=pg_stat_statements", "-c", "timezone=UTC")
        .withStartupTimeout(Duration.ofMinutes(3));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestSigningKey.configure(registry);
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AccessTokens accessTokens;
    @Autowired private MeterRegistry metrics;
    @Autowired private ServerTimings serverTimings;

    @TestConfiguration
    static class TimingConfiguration {
        @Bean
        ServerTimings serverTimings() {
            return new ServerTimings();
        }

        @Bean
        Filter performanceTimingFilter(ServerTimings timings) {
            return (request, response, chain) -> {
                long start = System.nanoTime();
                try {
                    chain.doFilter(request, response);
                } finally {
                    timings.samples.add(System.nanoTime() - start);
                }
            };
        }
    }

    static final class ServerTimings {
        private final ConcurrentLinkedQueue<Long> samples = new ConcurrentLinkedQueue<>();
    }

    @Test
    void benchmarkSearchAvailabilityAndBookingOverHttp() throws Exception {
        jdbc.execute("CREATE EXTENSION pg_stat_statements");
        new ResourceDatabasePopulator(new ClassPathResource("performance/fixture.sql")).execute(jdbc.getDataSource());
        var largeVenue = venue(1);
        var smallVenue = venue(2);
        var date = LocalDate.now(ZoneOffset.UTC).plusDays(2);
        var sport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            runRead(client, "search-5km-single", search(5000), 1, READ_REQUESTS, "$.items[*]", 20);
            runRead(client, "search-5km-concurrent", search(5000), CONCURRENCY, READ_REQUESTS, "$.items[*]", 20);
            runRead(client, "search-50km-concurrent", search(50000), CONCURRENCY, 48, "$.items[*]", 20);
            runRead(client, "availability-3-courts", availability(smallVenue, date, sport), CONCURRENCY,
                READ_REQUESTS, "$.courts[*].slots[*]", 36);
            runRead(client, "availability-24-courts", availability(largeVenue, date, sport), CONCURRENCY,
                READ_REQUESTS, "$.courts[*].slots[*]", 288);
            benchmarkBookings(client, largeVenue, date, sport);
        }
    }

    private void runRead(HttpClient client, String name, String path, int concurrency, int count,
                         String itemPath, int expectedItems) throws Exception {
        for (int i = 0; i < 6; i++) {
            var sample = send(client, request(path).GET().build());
            assertThat(sample.status()).isEqualTo(200);
            assertThat(JsonPath.<List<?>>read(sample.body(), itemPath)).hasSize(expectedItems);
        }
        var samples = measure(name, concurrency, count, workerTasks(concurrency, count,
            ignored -> () -> send(client, request(path).GET().build())));
        assertThat(samples).allSatisfy(sample -> assertThat(sample.status()).isEqualTo(200));
    }

    private void benchmarkBookings(HttpClient client, UUID venue, LocalDate date, UUID sport) throws Exception {
        var identities = IntStream.range(0, CONCURRENCY).mapToObj(this::createCustomer).toList();
        var independent = jdbc.query("""
            WITH chosen AS (
                SELECT id FROM catalog.courts WHERE venue_id = ? ORDER BY id LIMIT 8
            )
            SELECT s.court_id, s.id FROM chosen c JOIN availability.slots s ON s.court_id = c.id
            WHERE s.generated_on = ? ORDER BY s.starts_at, s.court_id
            """, (row, ignored) -> new Slot(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), venue, date);
        var hot = jdbc.query("""
            SELECT court_id, id FROM availability.slots
            WHERE generated_on = ? AND court_id = (SELECT min(id::text)::uuid FROM catalog.courts WHERE venue_id = ?)
            ORDER BY starts_at
            """, (row, ignored) -> new Slot(row.getObject(1, UUID.class), row.getObject(2, UUID.class)),
            date.plusDays(1), venue);
        assertThat(independent).hasSize(96);
        assertThat(hot).hasSize(HOT_ROUNDS);

        var tokens = identities.stream().map(this::token).toList();
        var first = independent.getFirst();
        var warmQuote = quote(client, first, sport, tokens.getFirst());
        assertThat(warmQuote.status()).isEqualTo(201);
        var warmHeld = reserve(client, warmQuote, tokens.getFirst());
        assertThat(warmHeld.status()).isEqualTo(201);

        var targets = independent.subList(CONCURRENCY, independent.size());
        var quoted = new Sample[targets.size()];
        measure("quote-distinct-courts", CONCURRENCY, targets.size(),
            workerTasks(CONCURRENCY, targets.size(), index ->
                () -> quoted[index] = quote(client, targets.get(index), sport, tokens.get(index % CONCURRENCY))));
        assertThat(quoted).allSatisfy(sample -> assertThat(sample.status()).isEqualTo(201));

        var holds = measure("hold-distinct-courts", CONCURRENCY, quoted.length,
            workerTasks(CONCURRENCY, quoted.length, index ->
                () -> reserve(client, quoted[index], tokens.get(index % CONCURRENCY))));
        assertThat(holds).allSatisfy(sample -> assertThat(sample.status()).isEqualTo(201));

        var hotQuotes = new Sample[HOT_ROUNDS * CONCURRENCY];
        try (var workers = Executors.newFixedThreadPool(CONCURRENCY)) {
            for (var future : workers.invokeAll(workerTasks(CONCURRENCY, hotQuotes.length, index ->
                () -> hotQuotes[index] = quote(client, hot.get(index / CONCURRENCY), sport,
                    tokens.get(index % CONCURRENCY))), 90, TimeUnit.SECONDS)) {
                future.get();
            }
        }
        assertThat(hotQuotes).allSatisfy(sample -> assertThat(sample.status()).isEqualTo(201));
        var rounds = new ArrayList<List<Callable<List<Sample>>>>();
        for (int round = 0; round < HOT_ROUNDS; round++) {
            int offset = round * CONCURRENCY;
            rounds.add(workerTasks(CONCURRENCY, CONCURRENCY, index ->
                () -> reserve(client, hotQuotes[offset + index], tokens.get(index))));
        }
        var hotHolds = measure("hold-hot-slot", CONCURRENCY, hotQuotes.length, rounds);
        for (int offset = 0; offset < hotHolds.size(); offset += CONCURRENCY) {
            var batch = hotHolds.subList(offset, offset + CONCURRENCY);
            assertThat(batch.stream().filter(sample -> sample.status() == 201).count()).isEqualTo(1);
            assertThat(batch.stream().filter(sample -> sample.status() == 409)).hasSize(CONCURRENCY - 1)
                .allSatisfy(sample -> assertThat(JsonPath.<String>read(sample.body(), "$.code"))
                    .isEqualTo("SLOT_UNAVAILABLE"));
        }

        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM booking.court_claims a JOIN booking.court_claims b
              ON a.court_id = b.court_id AND a.id < b.id AND a.starts_at < b.ends_at AND b.starts_at < a.ends_at
            WHERE a.released_at IS NULL AND b.released_at IS NULL
            """, Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM booking.court_claims WHERE released_at IS NULL
            """, Long.class)).isEqualTo(1L + targets.size() + HOT_ROUNDS);
    }

    private Identity createCustomer(int index) {
        var person = UUID.randomUUID();
        var session = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO identity.users (id, email_normalized, password_hash, status, created_at, updated_at)
            VALUES (?, ?, 'performance-fixture', 'ACTIVE', now(), now())
            """, person, "performance-" + index + "@example.test");
        jdbc.update("""
            INSERT INTO identity.user_roles (user_id, role_code, created_at, updated_at)
            VALUES (?, 'CUSTOMER', now(), now())
            """, person);
        jdbc.update("""
            INSERT INTO identity.refresh_sessions (id, user_id, issued_at, idle_expires_at, absolute_expires_at)
            VALUES (?, ?, now(), now() + interval '1 hour', now() + interval '2 hours')
            """, session, person);
        return new Identity(person, session);
    }

    private String token(Identity identity) {
        return accessTokens.issue(identity.actor(), identity.session(), Instant.now());
    }

    private Sample quote(HttpClient client, Slot slot, UUID sport, String token) {
        return post(client, "/api/v1/booking-quotes", token, """
            {"courtId":"%s","sportId":"%s","slotIds":["%s"]}
            """.formatted(slot.court(), sport, slot.id()));
    }

    private Sample reserve(HttpClient client, Sample quote, String token) {
        String quoteId = JsonPath.read(quote.body(), "$.quoteId");
        return post(client, "/api/v1/bookings", token, "{\"quoteId\":\"" + quoteId + "\"}");
    }

    private Sample post(HttpClient client, String path, String token, String payload) {
        return send(client, request(path).header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json").header("Idempotency-Key", UUID.randomUUID().toString())
            .POST(HttpRequest.BodyPublishers.ofString(payload)).build());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15));
    }

    private static Sample send(HttpClient client, HttpRequest request) {
        long began = System.nanoTime();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new Sample(response.statusCode(), response.body(), System.nanoTime() - began);
        } catch (java.io.IOException unavailable) {
            return new Sample(0, "", System.nanoTime() - began);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Load worker interrupted", interrupted);
        }
    }

    private static List<Callable<List<Sample>>> workerTasks(int concurrency, int count, IntFunction<Callable<Sample>> task) {
        return IntStream.range(0, concurrency).mapToObj(worker -> (Callable<List<Sample>>) () -> {
            var output = new ArrayList<Sample>();
            for (int index = worker; index < count; index += concurrency) output.add(task.apply(index).call());
            return output;
        }).toList();
    }

    private List<Sample> measure(String name, int concurrency, int count, List<Callable<List<Sample>>> group)
        throws Exception {
        return measure(name, concurrency, count, List.of(group));
    }

    private List<Sample> measure(String name, int concurrency, int count,
                                 Iterable<List<Callable<List<Sample>>>> groups) throws Exception {
        jdbc.execute("SELECT pg_stat_statements_reset()");
        serverTimings.samples.clear();
        var peakLocks = new AtomicInteger();
        var peakPending = new AtomicInteger();
        var observedLocks = new AtomicInteger();
        var pollCount = new AtomicInteger();
        var result = new ArrayList<Sample>();
        double seconds;
        try (var observer = DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
             var workers = Executors.newFixedThreadPool(concurrency);
             var sampler = Executors.newSingleThreadScheduledExecutor()) {
            try (var statement = observer.prepareStatement("""
                SELECT count(*) FROM pg_stat_activity
                WHERE application_name = 'playslot-perf' AND wait_event_type = 'Lock'
                """)) {
                var polling = sampler.scheduleWithFixedDelay(() -> {
                    try (var rows = statement.executeQuery()) {
                        rows.next();
                        int locked = rows.getInt(1);
                        peakLocks.accumulateAndGet(locked, Math::max);
                        observedLocks.addAndGet(locked);
                        pollCount.incrementAndGet();
                        var gauge = metrics.find("hikaricp.connections.pending").gauge();
                        if (gauge != null) peakPending.accumulateAndGet((int) gauge.value(), Math::max);
                    } catch (java.sql.SQLException failure) {
                        throw new IllegalStateException("Database wait sampling failed", failure);
                    }
                }, 0, 15, TimeUnit.MILLISECONDS);
                long began = System.nanoTime();
                try {
                    for (var group : groups) {
                        var completed = workers.invokeAll(group, 90, TimeUnit.SECONDS);
                        for (var future : completed) result.addAll(future.get());
                    }
                    seconds = (System.nanoTime() - began) / 1_000_000_000.0;
                } finally {
                    polling.cancel(false);
                    sampler.shutdown();
                    assertThat(sampler.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
                }
            }
        }
        assertThat(result).hasSize(count);
        var sorted = result.stream().sorted(Comparator.comparingLong(Sample::nanos)).toList();
        long successes = result.stream().filter(sample -> sample.status() >= 200 && sample.status() < 300).count();
        long conflicts = name.equals("hold-hot-slot") ? result.stream().filter(sample -> sample.status() == 409).count() : 0;
        long errors = result.size() - successes - conflicts;
        var server = serverTimings.samples.stream().sorted().toList();
        if (!server.isEmpty()) {
            int p95 = (int) Math.ceil(server.size() * .95) - 1;
            System.out.printf(Locale.ROOT, "PERF-SERVER %s samples=%d p95=%.1f%n",
                name, server.size(), server.get(p95) / 1_000_000.0);
        }
        System.out.printf(Locale.ROOT,
            "PERF %s clients=%d n=%d seconds=%.3f rps=%.1f p50=%.1f p95=%.1f p99=%.1f ok=%d conflicts=%d errors=%d"
                + " lockPeak=%d lockObservations=%d polls=%d poolWaitPeak=%d%n",
            name, concurrency, count, seconds, count / seconds, percentile(sorted, .50), percentile(sorted, .95),
            percentile(sorted, .99), successes, conflicts, errors, peakLocks.get(), observedLocks.get(),
            pollCount.get(), peakPending.get());
        jdbc.query("""
            SELECT regexp_replace(left(query, 150), '\\s+', ' ', 'g') AS statement, calls, total_exec_time, mean_exec_time
            FROM pg_stat_statements
            WHERE query NOT ILIKE '%pg_stat_%' AND query NOT ILIKE 'SET %'
            ORDER BY total_exec_time DESC LIMIT 4
            """, row -> {
                System.out.printf(Locale.ROOT, "PERF-SQL %s calls=%d totalMs=%.2f avgMs=%.2f %s%n",
                    name, row.getLong(2), row.getDouble(3), row.getDouble(4), row.getString(1));
            });
        return result;
    }

    private static double percentile(List<Sample> sorted, double quantile) {
        return sorted.get((int) Math.ceil(sorted.size() * quantile) - 1).nanos() / 1_000_000.0;
    }

    private UUID venue(int index) {
        return jdbc.queryForObject("SELECT md5('perf:venue:' || ?)::uuid", UUID.class, Integer.toString(index));
    }

    private static String search(int radius) {
        return "/api/v1/discovery/venues?latitude=12.9716&longitude=77.5946&radiusMeters=" + radius;
    }

    private static String availability(UUID venue, LocalDate date, UUID sport) {
        return "/api/v1/venues/" + venue + "/availability?date=" + date + "&sportId=" + sport;
    }

    private record Slot(UUID court, UUID id) {}
    private record Identity(UUID actor, UUID session) {}
    private record Sample(int status, String body, long nanos) {}
}
