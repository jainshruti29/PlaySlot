package com.playslot;

import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.playslot.availability.application.port.in.GenerateSlots;
import com.playslot.booking.application.port.in.CancelBooking;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.booking.application.port.in.ExpireBookingHolds;
import com.playslot.booking.application.port.in.ReserveSlots;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
    "playslot.booking.expiry.enabled=false",
    "playslot.mail.venue-decision-scheduling-enabled=false",
    "playslot.outbox.scheduling-enabled=false",
    "playslot.notification.scheduling-enabled=false",
    "playslot.booking.hold-duration=PT23H"
})
@Testcontainers
class BookingConcurrencyIT {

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
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private CourtInventoryGates gates;
    @Autowired private GenerateSlots generator;
    @Autowired private ReserveSlots reservations;
    @Autowired private ExpireBookingHolds expiry;
    @Autowired private CancelBooking cancellations;

    @Test
    void twoCustomersPlayingDifferentSportsCannotOwnTheSamePhysicalSlot() throws Exception {
        var f = fixture();
        UUID slot = f.slots().getFirst();
        var tennis = quote(f, f.customer(), f.tennis(), slot);
        var badminton = quote(f, f.other(), f.badminton(), slot);
        var results = race(f.court(), () -> reserve(tennis, "tennis"), () -> reserve(badminton, "badminton"));

        assertOneWinner(results);
        assertThat(activeOwners(slot)).containsExactly(winner(results).bookingId());
        assertCommittedSelection(f.court(), 1, 1);
    }

    @Test
    void losingOverlappingSelectionLeavesNoPartialReservationOrReceipt() throws Exception {
        var f = fixture();
        var slots = f.slots();
        var left = quote(f, f.customer(), f.tennis(), slots.get(1), slots.get(0));
        var right = quote(f, f.other(), f.tennis(), slots.get(1), slots.get(2));
        var results = race(f.court(), () -> reserve(left, "left"), () -> reserve(right, "right"));

        assertOneWinner(results);
        UUID winner = winner(results).bookingId();
        assertThat(activeOwners(slots.get(1))).containsExactly(winner);
        slots.forEach(slot -> assertThat(activeOwners(slot)).hasSizeLessThanOrEqualTo(1));
        assertThat(slots.stream().filter(slot -> activeOwners(slot).contains(winner)).count()).isEqualTo(2);
        assertThat(bookingItems(winner)).hasSize(2);
        assertCommittedSelection(f.court(), 1, 2);
    }

    @Test
    void concurrentIdenticalRetriesReturnTheSameHold() throws Exception {
        var f = fixture();
        UUID slot = f.slots().getFirst();
        var quote = quote(f, f.customer(), f.tennis(), slot);
        var results = race(f.court(), () -> reserve(quote, "retry"), () -> reserve(quote, "retry"));

        assertThat(results.get(0)).isInstanceOf(ReserveSlots.Hold.class).isEqualTo(results.get(1));
        assertThat(activeOwners(slot)).containsExactly(winner(results).bookingId());
        assertCommittedSelection(f.court(), 1, 1);
    }

    @Test
    void expiredHoldCannotBeConfirmedDuringExpiryOrAfterResale() throws Exception {
        var f = fixture();
        UUID slot = f.slots().getFirst();
        UUID overdue = seedExpired(f, slot);
        var results = race(null, () -> confirmIfPending(f.court(), overdue), expiry::expireNext);
        assertThat(results.getFirst()).isEqualTo(false);
        if (Boolean.FALSE.equals(results.get(1))) {
            // The scanner deliberately skips a court locked by the confirmation attempt.
            assertThat(expiry.expireNext()).isTrue();
        } else {
            assertThat(results.get(1)).isEqualTo(true);
        }
        assertThat(status(overdue)).isEqualTo("EXPIRED");
        assertThat(activeOwners(slot)).isEmpty();

        var replacement = reservations.reserve(f.other(), "new-owner", quote(f, f.other(), f.tennis(), slot));
        assertThat(confirmIfPending(f.court(), overdue)).isFalse();
        assertThat(expiry.expireNext()).isFalse();
        assertThat(activeOwners(slot)).containsExactly(replacement.bookingId());
    }

    @Test
    void cancellationAndResaleLeaveOnlyTheNewHoldAndCannotReleaseItOnReplay() throws Exception {
        var f = fixture();
        UUID slot = f.slots().getFirst();
        var first = reservations.reserve(f.customer(), "original", quote(f, f.customer(), f.tennis(), slot));
        assertThat(confirmIfPending(f.court(), first.bookingId())).isTrue();
        var resale = quote(f, f.other(), f.tennis(), slot);
        var results = race(f.court(), () -> cancel(f.customer(), first.bookingId()), () -> reserve(resale, "resale"));

        assertThat(results.getFirst()).isInstanceOfSatisfying(CancelBooking.Result.class, result ->
            assertThat(result.refundRequested()).isTrue());

        var replacement = reservations.reserve(f.other(), "resale", resale);
        assertThat(results.get(1)).isIn(ReserveSlots.Failure.SLOT_UNAVAILABLE, replacement);
        assertThat(cancel(f.customer(), first.bookingId())).isEqualTo(results.getFirst());
        assertThat(activeOwners(slot)).containsExactly(replacement.bookingId());
        assertThat(status(first.bookingId())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM booking.outbox_events WHERE booking_id = ? AND event_type = 'REFUND_REQUIRED'
            """, Integer.class, first.bookingId())).isEqualTo(1);
    }

    private List<Object> race(UUID court, Callable<Object> first, Callable<Object> second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> awaitStart(ready, start, first));
            var b = workers.submit(() -> awaitStart(ready, start, second));
            boolean bothReady = ready.await(15, TimeUnit.SECONDS);
            try {
                assertThat(bothReady).isTrue();
                if (court != null) {
                    new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
                        gates.lock(List.of(court));
                        start.countDown();
                        awaitDatabaseWaiters();
                    });
                }
            } finally {
                start.countDown();
            }
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        }
    }

    private void awaitDatabaseWaiters() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        do {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            int waiting = jdbc.queryForObject("""
                SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                    AND (ltrim(query) LIKE 'SELECT court_id FROM booking.court_inventory_gates%'
                        OR ltrim(query) LIKE 'INSERT INTO booking.idempotency_records%')
                """, Integer.class);
            if (waiting >= 2) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for the competing transactions", interrupted);
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Both concurrent requests should wait on a database lock");
    }

    private static Object awaitStart(CountDownLatch ready, CountDownLatch start, Callable<Object> work) throws Exception {
        ready.countDown();
        assertThat(start.await(15, TimeUnit.SECONDS)).isTrue();
        return work.call();
    }

    private Object reserve(ReserveSlots.Quote quote, String key) {
        try {
            return reservations.reserve(quote.customerId(), key, quote);
        } catch (ReserveSlots.Rejected rejection) {
            return rejection.failure();
        }
    }

    private void assertOneWinner(List<Object> outcomes) {
        assertThat(outcomes).contains(ReserveSlots.Failure.SLOT_UNAVAILABLE).anyMatch(ReserveSlots.Hold.class::isInstance);
    }

    private static ReserveSlots.Hold winner(List<Object> outcomes) {
        return outcomes.stream().filter(ReserveSlots.Hold.class::isInstance).map(ReserveSlots.Hold.class::cast)
            .findFirst().orElseThrow();
    }

    private void assertCommittedSelection(UUID court, int bookings, int items) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.bookings WHERE court_id = ?", Integer.class, court))
            .isEqualTo(bookings);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.booking_items WHERE court_id = ?", Integer.class, court))
            .isEqualTo(items);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM booking.idempotency_records r JOIN booking.bookings b ON r.booking_id = b.id
            WHERE b.court_id = ? AND r.operation = 'RESERVE'
            """, Integer.class, court)).isEqualTo(bookings);
    }

    private List<UUID> activeOwners(UUID slot) {
        return jdbc.queryForList("""
            SELECT c.booking_id
            FROM availability.slots s
            JOIN booking.court_claims c ON c.court_id = s.court_id AND c.released_at IS NULL
                AND tstzrange(c.starts_at, c.ends_at, '[)') && tstzrange(s.starts_at, s.ends_at, '[)')
            WHERE s.id = ?
            """, UUID.class, slot);
    }

    private List<UUID> bookingItems(UUID booking) {
        return jdbc.queryForList("SELECT slot_id FROM booking.booking_items WHERE booking_id = ? ORDER BY item_no",
            UUID.class, booking);
    }

    private String status(UUID booking) {
        return jdbc.queryForObject("SELECT status FROM booking.bookings WHERE id = ?", String.class, booking);
    }

    private boolean confirmIfPending(UUID court, UUID booking) {
        try {
            return Boolean.TRUE.equals(new TransactionTemplate(transactions).execute(transaction -> {
                gates.lock(List.of(court));
                if (!"PENDING_PAYMENT".equals(status(booking))) {
                    return false;
                }
                jdbc.update("""
                    UPDATE booking.court_claims SET kind = 'BOOKED', hold_expires_at = NULL WHERE booking_id = ?
                    """, booking);
                jdbc.update("""
                    UPDATE booking.bookings SET status = 'CONFIRMED',
                        confirmed_at = greatest(created_at, statement_timestamp()),
                        updated_at = greatest(updated_at, statement_timestamp()) WHERE id = ?
                    """, booking);
                return true;
            }));
        } catch (DataIntegrityViolationException error) {
            if (error.getMostSpecificCause() instanceof SQLException sql && "23514".equals(sql.getSQLState())
                    && sql.getMessage().contains("Confirmation requires an unexpired customer hold")) {
                return false;
            }
            throw error;
        }
    }

    private CancelBooking.Result cancel(UUID actor, UUID booking) {
        return asCustomer(actor, () -> cancellations.cancel(actor, booking, "cancel", CancelBooking.Reason.CUSTOMER_REQUEST));
    }

    private static <T> T asCustomer(UUID actor, Supplier<T> action) {
        var context = SecurityContextHolder.createEmptyContext();
        var jwt = Jwt.withTokenValue("test-customer").header("alg", "HS256").subject(actor.toString()).build();
        context.setAuthentication(new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID seedExpired(Fixture f, UUID slot) {
        UUID booking = UUID.randomUUID();
        UUID claim = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
            jdbc.update("""
                INSERT INTO booking.bookings (id, court_id, sport_id, customer_user_id, created_by, quote_id,
                    channel, status, starts_at, ends_at, total_paise, cancellation_policy_snapshot, created_at, updated_at)
                SELECT ?, court_id, ?, ?, ?, ?, 'CUSTOMER', 'PENDING_PAYMENT', starts_at, ends_at,
                    1500, '{"version":1}', now() - interval '10 minutes', now() - interval '10 minutes'
                FROM availability.slots WHERE id = ?
                """, booking, f.tennis(), f.customer(), f.customer(), UUID.randomUUID(), slot);
            jdbc.update("""
                INSERT INTO booking.booking_items (booking_id, court_id, item_no, slot_id, starts_at, ends_at, amount_paise)
                SELECT ?, court_id, 1, id, starts_at, ends_at, 1500 FROM availability.slots WHERE id = ?
                """, booking, slot);
            jdbc.update("""
                INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at, hold_expires_at, booking_id, created_at)
                SELECT ?, court_id, 'HELD', starts_at, ends_at, now() - interval '5 minutes', ?, now() - interval '10 minutes'
                FROM availability.slots WHERE id = ?
                """, claim, booking, slot);
            jdbc.update("""
                INSERT INTO booking.slot_holds (booking_id, claim_id, expires_at, created_at)
                VALUES (?, ?, now() - interval '5 minutes', now() - interval '10 minutes')
                """, booking, claim);
        });
        return booking;
    }

    private Fixture fixture() {
        UUID venue = UUID.randomUUID();
        UUID court = UUID.randomUUID();
        UUID schedule = UUID.randomUUID();
        UUID tennis = sport("tennis");
        UUID badminton = sport("badminton");
        var date = LocalDate.now(ZoneOffset.UTC).plusDays(3);
        jdbc.update("""
            INSERT INTO catalog.venues (id, name, address_line_1, locality, region, postal_code, country_code,
                location, time_zone, publication_state, approval_state, created_at, updated_at)
            VALUES (?, 'Booking Venue', '1 Court Road', 'Test', 'Test', '00000', 'IN',
                public.ST_SetSRID(public.ST_MakePoint(72, 19), 4326)::public.geography,
                'UTC', 'PUBLISHED', 'APPROVED', now(), now())
            """, venue);
        jdbc.update("""
            INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at)
            VALUES (?, ?, 'Shared Court', 'ACTIVE', now(), now())
            """, court, venue);
        jdbc.update("INSERT INTO catalog.court_sports (court_id, sport_id) VALUES (?, ?), (?, ?)",
            court, tennis, court, badminton);
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
        jdbc.update("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            VALUES (?, ?, 1, ?, 'UTC')
            """, schedule, venue, date.minusDays(1));
        jdbc.update("""
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, ?, 540, 720)
            """, schedule, date.getDayOfWeek().getValue());
        assertThat(generator.generate(court, date).activated()).isEqualTo(3);
        var slots = jdbc.queryForList("SELECT id FROM availability.slots WHERE court_id = ? ORDER BY starts_at",
            UUID.class, court);
        return new Fixture(court, tennis, badminton, customer(), customer(), slots);
    }

    private UUID sport(String code) {
        return jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = ?", UUID.class, code);
    }

    private UUID customer() {
        UUID actor = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO identity.users (id, email_normalized, password_hash, status, created_at, updated_at)
            VALUES (?, ?, 'fixture-hash', 'ACTIVE', now(), now())
            """, actor, actor + "@example.test");
        return actor;
    }

    private static ReserveSlots.Quote quote(Fixture f, UUID actor, UUID sport, UUID... slots) {
        return new ReserveSlots.Quote(UUID.randomUUID(), actor, f.court(), sport,
            java.time.Instant.now().plusSeconds(600),
            Arrays.stream(slots).map(slot -> new ReserveSlots.Item(slot, 1500, null)).toList(), "{\"version\":1}");
    }

    private record Fixture(UUID court, UUID tennis, UUID badminton, UUID customer, UUID other, List<UUID> slots) {}
}
