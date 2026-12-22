package com.playslot;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.playslot.booking.application.port.in.CancelBooking;
import com.playslot.booking.application.port.in.ExpireBookingHolds;
import com.playslot.identity.application.port.out.AccessTokens;
import com.playslot.payment.application.port.in.ProcessPaymentCaptures;
import com.playslot.payment.application.port.in.PaymentReconciliationAlerts;
import com.playslot.payment.application.port.in.ProcessRefunds;
import com.playslot.payment.application.port.in.ReconcilePayments;
import com.playslot.payment.application.port.in.SandboxPaymentOrders;
import com.playslot.payment.application.port.out.CaptureLookup;
import com.playslot.payment.application.port.out.OrderProvider;
import com.playslot.payment.application.port.out.PaymentStateLookup;
import com.playslot.payment.application.port.out.RefundProvider;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "playslot.booking.expiry.enabled=false",
    "playslot.mail.venue-decision-scheduling-enabled=false",
    "playslot.outbox.scheduling-enabled=false",
    "playslot.notification.scheduling-enabled=false",
    "playslot.notification.templates.registration.subject=Welcome to the PlaySlot test inbox",
    "playslot.payment.razorpay.enabled=true",
    "playslot.payment.razorpay.key-id=rzp_test_fixture",
    "playslot.payment.razorpay.key-secret=fixture-only",
    "playslot.payment.razorpay.webhook.enabled=true",
    "playslot.payment.razorpay.capture-scheduling.enabled=false",
    "playslot.payment.razorpay.refund-scheduling.enabled=false",
    "playslot.payment.razorpay.reconciliation-scheduling.delay-ms=3600000",
    "playslot.payment.razorpay.webhook.account-id=acc_fixture",
    "playslot.payment.razorpay.webhook.secret=fixture-webhook",
    "playslot.payment.razorpay.webhook.previous-secret=fixture-previous"
})
@Testcontainers
class PaymentSchemaIT {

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

    @Autowired private SandboxPaymentOrders sandboxOrders;
    @Autowired private FakeOrders fakeOrders;
    @Autowired private ProcessPaymentCaptures captureWorker;
    @Autowired private ExpireBookingHolds expiry;
    @Autowired private CancelBooking cancellations;
    @Autowired private ProcessRefunds refunds;
    @Autowired private ReconcilePayments reconciliation;
    @Autowired private PaymentReconciliationAlerts reconciliationAlerts;
    @Autowired private MeterRegistry metrics;
    @Autowired private AccessTokens accessTokens;
    @Autowired private com.playslot.identity.application.port.in.RegisterCustomer registration;
    @Autowired private com.playslot.notification.application.port.in.DispatchCustomerNotifications customerNotifications;
    @Autowired private com.playslot.notification.application.port.out.CustomerNotificationWork customerNotificationWork;
    @Autowired private com.playslot.notification.application.port.in.PublishBusinessEvents outbox;
    @Autowired private com.playslot.notification.application.port.in.DispatchVenueDecisionEmails venueDecisionEmails;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    // Actuator discovers concrete JavaMailSenderImpl beans when constructing its mail probe.
    private org.springframework.mail.javamail.JavaMailSenderImpl mail;

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeProviderConfiguration {
        @Bean
        @Primary
        FakeOrders fakeOrders() {
            return new FakeOrders();
        }
    }

    static final class FakeOrders implements OrderProvider, CaptureLookup, RefundProvider, PaymentStateLookup {
        private final AtomicInteger requests = new AtomicInteger();
        private final ConcurrentHashMap<String, Verified> captures = new ConcurrentHashMap<>();
        private final java.util.Set<String> unavailableCaptures = ConcurrentHashMap.newKeySet();
        private final ConcurrentHashMap<String, Payment> paymentStates = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, RefundProvider.State> refundStates = new ConcurrentHashMap<>();

        private final ConcurrentHashMap<String, java.util.List<UUID>> refundOperations = new ConcurrentHashMap<>();

        @Override
        public Result submit(String paymentId, UUID operationId, long amountPaise, String currency) {
            var submitted = refundOperations.computeIfAbsent(paymentId, key -> new java.util.concurrent.CopyOnWriteArrayList<>());
            submitted.add(operationId);
            if ("pay_partial077".equals(paymentId) && submitted.size() == 1) throw new Uncertain();
            return new Result("rfnd_" + operationId.toString().replace("-", ""),
                "pay_full077".equals(paymentId) ? RefundProvider.State.FAILED : RefundProvider.State.SUBMITTED);
        }

        @Override
        public Result fetchRefund(String paymentId, String refundId, long amountPaise, String currency) {
            return new Result(refundId, refundStates.getOrDefault(refundId, RefundProvider.State.SUCCEEDED));
        }

        @Override
        public Payment fetchPayment(String paymentId) {
            return Optional.ofNullable(paymentStates.get(paymentId)).orElseThrow(Uncertain::new);
        }

        @Override
        public Optional<Verified> fetchCapture(String paymentId, String orderId) {
            if (paymentId != null && unavailableCaptures.contains(paymentId)) throw new Uncertain();
            return paymentId == null ? Optional.empty() : Optional.ofNullable(captures.get(paymentId));
        }

        @Override
        public String publicKey() {
            return "rzp_test_fixture";
        }

        @Override
        public Created create(UUID operationId, long amountPaise, String currency) {
            requests.incrementAndGet();
            return new Created("order_" + operationId.toString().replace("-", ""), amountPaise, currency,
                operationId.toString());
        }
    }

    @LocalServerPort private int port;

    @Test
    void supportCasesEnforceOwnershipAndAuditAdministratorActions() throws Exception {
        var own = checkoutOrder(false);
        var other = checkoutOrder(false);
        UUID owner = bookingCustomer(own.booking());
        UUID outsider = bookingCustomer(other.booking());
        UUID payment = jdbc.queryForObject("SELECT id FROM payment.payment_orders WHERE booking_id = ?",
            UUID.class, own.booking());
        UUID otherPayment = jdbc.queryForObject("SELECT id FROM payment.payment_orders WHERE booking_id = ?",
            UUID.class, other.booking());
        String customerToken = sessionToken(owner, "CUSTOMER");
        String outsiderToken = sessionToken(outsider, "CUSTOMER");
        String base = "/api/v1/me/support-cases";
        String admin = "/api/v1/admin/support-cases";
        String input = """
            {"bookingId":"%s","paymentId":"%s","category":"PAYMENT","subject":"Refund question","description":"Please check the payment."}
            """.formatted(own.booking(), payment);
        try (var client = HttpClient.newHttpClient()) {
            assertThat(supportWrite(client, "POST", base, outsiderToken, "foreign", input).statusCode()).isEqualTo(404);
            assertThat(supportWrite(client, "POST", base, customerToken, "mismatch",
                input.replace(payment.toString(), otherPayment.toString())).statusCode()).isEqualTo(404);
            var created = supportWrite(client, "POST", base, customerToken, "ticket-088", input);
            assertThat(created.statusCode()).isEqualTo(201);
            String id = JsonPath.read(created.body(), "$.id");
            var replay = supportWrite(client, "POST", base, customerToken, "ticket-088", input);
            assertThat(JsonPath.<String>read(replay.body(), "$.id")).isEqualTo(id);
            assertThat(supportWrite(client, "POST", base, customerToken, "ticket-088",
                input.replace("Refund question", "Changed request")).statusCode()).isEqualTo(409);
            assertThat(readPayment(client, base + "/" + id, outsiderToken).statusCode()).isEqualTo(404);
            assertThat(readPayment(client, base + "/" + id + "/history", outsiderToken).statusCode()).isEqualTo(404);
            assertThat(supportWrite(client, "POST", base + "/" + id + "/comments", outsiderToken, "foreign-comment",
                "{\"message\":\"hidden\"}").statusCode()).isEqualTo(404);
            assertThat(JsonPath.<List<String>>read(readPayment(client, base, outsiderToken).body(), "$.items[*].id"))
                .isEmpty();
            assertThat(readPayment(client, admin, customerToken).statusCode()).isEqualTo(403);
            assertThat(readPayment(client, admin + "/" + id + "/history", customerToken).statusCode()).isEqualTo(403);
            String adminToken = sessionToken(outsider, "ADMIN");
            String status = admin + "/" + id + "/status";
            assertThat(supportWrite(client, "PATCH", status, customerToken, null,
                "{\"status\":\"IN_PROGRESS\",\"expectedVersion\":0}").statusCode()).isEqualTo(403);
            assertThat(supportWrite(client, "POST", admin + "/" + id + "/comments", customerToken, "spoofed-reply",
                "{\"message\":\"Not an administrator.\"}").statusCode()).isEqualTo(403);
            assertThat(supportWrite(client, "PATCH", status, adminToken, null,
                "{\"status\":\"CLOSED\",\"expectedVersion\":0}").statusCode()).isEqualTo(409);
            assertThat(supportWrite(client, "PATCH", status, adminToken, null,
                "{\"status\":\"IN_PROGRESS\",\"expectedVersion\":0}").statusCode()).isEqualTo(200);
            assertThat(supportWrite(client, "PATCH", status, adminToken, null,
                "{\"status\":\"RESOLVED\",\"expectedVersion\":0}").statusCode()).isEqualTo(409);
            for (int index = 0; index < 2; index++) {
                assertThat(supportWrite(client, "POST", admin + "/" + id + "/comments", adminToken, "reply",
                    "{\"message\":\"Reviewing your payment.\"}").statusCode()).isEqualTo(204);
            }
            assertThat(supportWrite(client, "POST", base + "/" + id + "/comments", customerToken, "customer-reply",
                "{\"message\":\"Thank you.\"}").statusCode()).isEqualTo(204);
            assertThat(JsonPath.<Boolean>read(readPayment(client, admin + "/" + id + "/history?size=1", adminToken)
                .body(), "$.hasNext")).isTrue();
            String audit = readPayment(client, admin + "/" + id + "/history", adminToken).body();
            assertThat(JsonPath.<List<String>>read(audit, "$.items[*].eventType"))
                .containsExactly("COMMENT_ADDED", "COMMENT_ADDED", "STATUS_CHANGED", "CREATED");
            assertThat(JsonPath.<String>read(audit, "$.items[1].actorId")).isEqualTo(outsider.toString());
            String timeline = readPayment(client, base + "/" + id + "/history", customerToken).body();
            assertThat(timeline).contains("Reviewing your payment.").doesNotContain(outsider.toString());
            assertThat(JsonPath.<String>read(readPayment(client, base + "/" + id, customerToken).body(), "$.status"))
                .isEqualTo("IN_PROGRESS");
        }
    }

    private HttpResponse<String> supportWrite(HttpClient client, String method, String path, String token,
                                               String key, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        if (key != null) request.header("Idempotency-Key", key);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void providerFailureCannotRollBackBookingAndConcurrentWorkersRespectTheLease() throws Exception {
        postponeOtherNotifications();
        var order = checkoutOrder(false);
        UUID customer = bookingCustomer(order.booking());
        String email = customer + "@example.test";
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        double retriesBefore = notificationMetric("PENDING", "PROVIDER_UNAVAILABLE");
        double failuresBefore = notificationMetric("FAILED", "PROVIDER_UNAVAILABLE");
        org.mockito.Mockito.doAnswer(call -> {
            org.springframework.mail.SimpleMailMessage message = call.getArgument(0);
            if (message.getTo() == null || !List.of(message.getTo()).contains(email)) return null;
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
            }
            throw new org.springframework.mail.MailSendException("fixture outage");
        }).when(mail).send(org.mockito.ArgumentMatchers.any(org.springframework.mail.SimpleMailMessage.class));
        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, order, "evt_notificationWorker087", "pay_notificationWorker087", 1500);
            captureWorker.processDue();
        }
        assertThat(bookingState(order.booking())).isEqualTo("CONFIRMED");
        assertThat(calls.get()).isZero();
        publishQueuedEvents();
        jdbc.update("""
            UPDATE notification.customer_deliveries SET next_attempt_at = now() + interval '1 day'
            WHERE status = 'PENDING' AND recipient_id <> ?
            """, customer);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(
            tx -> customerNotifications.dispatchDue()))
            .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        assertThat(calls.get()).isZero();

        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(customerNotifications::dispatchDue);
            try {
                assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
                workers.submit(customerNotifications::dispatchDue).get(30, TimeUnit.SECONDS);
                assertThat(calls.get()).isEqualTo(1);
                assertThat(bookingState(order.booking())).isEqualTo("CONFIRMED");
            } finally {
                release.countDown();
            }
            first.get(30, TimeUnit.SECONDS);
        }
        assertThat(notificationRetryDelay(customer)).isBetween(30L, 60L);
        customerNotifications.dispatchDue();
        assertThat(calls.get()).isEqualTo(1);
        for (int attempt = 2; attempt <= 5; attempt++) {
            makeNotificationsDue(customer);
            customerNotifications.dispatchDue();
            if (attempt < 5) {
                long minutes = 1L << (attempt - 1);
                assertThat(notificationRetryDelay(customer)).isBetween(minutes * 60 - 30, minutes * 60);
            }
        }
        customerNotifications.dispatchDue();
        assertThat(calls.get()).isEqualTo(5);
        assertThat(deliveryStatuses(customer)).containsExactly("BOOKING_CONFIRMATION:FAILED");
        assertThat(notificationMetric("PENDING", "PROVIDER_UNAVAILABLE") - retriesBefore).isEqualTo(4);
        assertThat(notificationMetric("FAILED", "PROVIDER_UNAVAILABLE") - failuresBefore).isEqualTo(1);
        assertThat(bookingState(order.booking())).isEqualTo("CONFIRMED");
    }

    @Test
    void expiredDeliveryLeaseCanBeReclaimedAndAnOldWorkerCannotAcknowledgeIt() {
        postponeOtherNotifications();
        String email = UUID.randomUUID() + "@example.test";
        assertThat(registration.register(email, "fixture registration password")).isTrue();
        var old = customerNotificationWork.claimNext().orElseThrow();
        makeNotificationsDue(jdbc.queryForObject("SELECT id FROM identity.users WHERE email_normalized = ?",
            UUID.class, email));
        var replacement = customerNotificationWork.claimNext().orElseThrow();
        assertThat(replacement.id()).isEqualTo(old.id());
        assertThat(replacement.lease()).isNotEqualTo(old.lease());
        assertThat(replacement.attempts()).isEqualTo(old.attempts() + 1);
        var sent = com.playslot.notification.application.port.out.CustomerNotificationWork.Outcome.SENT;
        assertThat(customerNotificationWork.finish(old, sent)).isFalse();
        assertThat(customerNotificationWork.finish(replacement, sent)).isTrue();
    }

    private double notificationMetric(String outcome, String reason) {
        var counter = metrics.find("playslot.notification.deliveries")
            .tags("channel", "EMAIL", "outcome", outcome, "reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private long notificationRetryDelay(UUID recipient) {
        return jdbc.queryForObject("""
            SELECT extract(epoch FROM next_attempt_at - statement_timestamp())::bigint
            FROM notification.customer_deliveries WHERE recipient_id = ? AND status = 'PENDING'
            """, Long.class, recipient);
    }

    private void makeNotificationsDue(UUID recipient) {
        jdbc.update("""
            UPDATE notification.customer_deliveries SET next_attempt_at = now()
            WHERE recipient_id = ? AND status = 'PENDING'
            """, recipient);
    }

    private void postponeOtherNotifications() {
        jdbc.update("""
            UPDATE notification.customer_deliveries SET next_attempt_at = now() + interval '1 day'
            WHERE status = 'PENDING'
            """);
    }

    @Test
    void deliversFourTemplatesToMailpitAndRetriesRegistrationWithoutDuplicates() throws Exception {
        postponeOtherNotifications();
        try (var inbox = new org.testcontainers.containers.GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.27.4"))
                .withExposedPorts(1025, 8025)) {
            inbox.start();
            var smtp = new org.springframework.mail.javamail.JavaMailSenderImpl();
            smtp.setHost(inbox.getHost());
            smtp.setPort(inbox.getMappedPort(1025));
            smtp.getJavaMailProperties().setProperty("mail.smtp.connectiontimeout", "3000");
            smtp.getJavaMailProperties().setProperty("mail.smtp.timeout", "3000");
            String email = UUID.randomUUID() + "@example.test";
            var welcomeAttempts = new AtomicInteger();
            org.mockito.Mockito.doAnswer(call -> {
                org.springframework.mail.SimpleMailMessage message = call.getArgument(0);
                if (message.getTo() != null && List.of(message.getTo()).contains(email)) {
                    if ("Welcome to the PlaySlot test inbox".equals(message.getSubject())
                            && welcomeAttempts.getAndIncrement() == 0) {
                        throw new org.springframework.mail.MailSendException("fixture temporary failure");
                    }
                    smtp.send(message);
                }
                return null;
            }).when(mail).send(org.mockito.ArgumentMatchers.any(org.springframework.mail.SimpleMailMessage.class));
            assertThat(registration.register(email, "fixture registration password")).isTrue();
            assertThat(registration.register(email, "fixture registration password")).isFalse();
            UUID customer = jdbc.queryForObject("SELECT id FROM identity.users WHERE email_normalized = ?",
                UUID.class, email);
            customerNotifications.dispatchDue();
            assertThat(deliveryStatuses(customer)).containsExactly("REGISTRATION:PENDING");
            jdbc.update("""
                UPDATE notification.customer_deliveries SET next_attempt_at = now()
                WHERE recipient_id = ? AND template = 'REGISTRATION'
                """, customer);
            customerNotifications.dispatchDue();
            assertThat(deliveryStatuses(customer)).containsExactly("REGISTRATION:SENT");

            var order = checkoutOrder(false, 5000, customer);
            String payment = "pay_notifications086";
            try (var client = HttpClient.newHttpClient()) {
                captureEvent(client, order, "evt_notifications086", payment, 1500);
                captureWorker.processDue();
                publishQueuedEvents();
                dispatchQueuedNotifications();
                assertThat(deliveryStatuses(customer)).contains("BOOKING_CONFIRMATION:SENT");

                cancelAsCustomer(order.booking());
                publishQueuedEvents();
                refunds.processDue();
                makeRefundDue(payment);
                refunds.processDue();
                publishQueuedEvents();
                dispatchQueuedNotifications();
                dispatchQueuedNotifications();
                assertThat(deliveryStatuses(customer)).containsExactly("BOOKING_CONFIRMATION:SENT",
                    "CANCELLATION:SENT", "REFUND:SENT", "REGISTRATION:SENT");

                String api = "http://" + inbox.getHost() + ":" + inbox.getMappedPort(8025) + "/api/v1/";
                String messages = mailpit(client, api + "messages");
                assertThat(JsonPath.<List<String>>read(messages, "$.messages[*].Subject")).containsExactlyInAnyOrder(
                    "Welcome to the PlaySlot test inbox", "Your PlaySlot booking is confirmed",
                    "Your PlaySlot booking was cancelled", "Your PlaySlot refund was processed");
                assertThat(JsonPath.<List<String>>read(messages, "$.messages[*].To[*].Address"))
                    .containsOnly(email).hasSize(4);
                String refundMessage = JsonPath.<List<String>>read(messages,
                    "$.messages[?(@.Subject == 'Your PlaySlot refund was processed')].ID").getFirst();
                assertThat(JsonPath.<String>read(mailpit(client, api + "message/" + refundMessage), "$.Text"))
                    .contains("INR 7.50", order.booking().toString());
            }
        }
    }

    private List<String> deliveryStatuses(UUID recipient) {
        return jdbc.queryForList("""
            SELECT template || ':' || status FROM notification.customer_deliveries
            WHERE recipient_id = ? ORDER BY template
            """, String.class, recipient);
    }

    private void dispatchQueuedNotifications() {
        for (int batch = 0; batch < 16; batch++) customerNotifications.dispatchDue();
    }

    private static String mailpit(HttpClient client, String url) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    @Test
    void outboxRollsBackWithItsSourceThenPublishesWithRetriesAndExposesTerminalFailures() throws Exception {
        var order = checkoutOrder(false);
        UUID rolledBack = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                INSERT INTO booking.outbox_events (id, booking_id, event_type, occurred_at)
                VALUES (?, ?, 'BOOKING_CANCELLED', now())
                """, rolledBack, order.booking());
            assertThat(outboxStatus(rolledBack)).isEqualTo("PENDING");
            tx.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification.business_outbox WHERE event_id = ?",
            Integer.class, rolledBack)).isZero();
        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, order, "evt_outbox085", "pay_outbox085", 1500);
            captureWorker.processDue();
            cancelAsCustomer(order.booking());
            assertThat(jdbc.queryForList("""
                SELECT event_type FROM notification.business_outbox WHERE booking_id = ?
                """, String.class, order.booking())).containsExactlyInAnyOrder("BOOKING_HELD", "PAYMENT_ORDER_READY",
                    "PAYMENT_CAPTURED", "BOOKING_CONFIRMED", "BOOKING_CANCELLED", "REFUND_REQUIRED");
            refunds.processDue();
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM payment.refunds r JOIN payment.payment_attempts a ON a.id = r.payment_attempt_id
                WHERE a.provider_payment_id = 'pay_outbox085'
                """, Integer.class)).isZero();

            UUID retry = businessEvent(order.booking(), "BOOKING_CONFIRMED");
            UUID terminal = businessEvent(order.booking(), "BOOKING_CANCELLED");
            jdbc.update("UPDATE notification.business_outbox SET attempts = 7 WHERE event_id = ?", terminal);
            // Reject these two rows at the real persistence sink in the disposable database.
            jdbc.execute("""
                ALTER TABLE notification.published_business_events ADD CONSTRAINT fixture_publication_failure
                CHECK (event_id NOT IN ('%s', '%s'))
                """.formatted(retry, terminal));
            try (var workers = Executors.newFixedThreadPool(2)) {
                var first = workers.submit(this::publishQueuedEvents);
                var second = workers.submit(this::publishQueuedEvents);
                first.get(60, TimeUnit.SECONDS);
                second.get(60, TimeUnit.SECONDS);
                assertThat(outboxStatus(retry)).isEqualTo("PENDING");
                assertThat(outboxStatus(terminal)).isEqualTo("FAILED");
                assertThat(jdbc.queryForObject("""
                    SELECT next_attempt_at > clock_timestamp() FROM notification.business_outbox WHERE event_id = ?
                    """, Boolean.class, retry)).isTrue();
                UUID customer = bookingCustomer(order.booking());
                String endpoint = "/api/v1/admin/outbox";
                assertThat(readPayment(client, endpoint, null).statusCode()).isEqualTo(401);
                assertThat(readPayment(client, endpoint, sessionToken(customer, "CUSTOMER")).statusCode()).isEqualTo(403);
                var failures = readPayment(client, endpoint + "?limit=1", sessionToken(customer, "ADMIN"));
                assertThat(failures.statusCode()).isEqualTo(200);
                assertThat(JsonPath.<String>read(failures.body(), "$.failures[0].eventId")).isEqualTo(terminal.toString());
                assertThat(JsonPath.<String>read(failures.body(), "$.failures[0].errorCode")).isEqualTo("PUBLICATION_ERROR");
            } finally {
                jdbc.execute("ALTER TABLE notification.published_business_events DROP CONSTRAINT fixture_publication_failure");
            }
            jdbc.update("UPDATE notification.business_outbox SET next_attempt_at = now() WHERE event_id = ?", retry);
            publishQueuedEvents();
            publishQueuedEvents();
            assertThat(outboxStatus(retry)).isEqualTo("PUBLISHED");
            assertThat(outboxStatus(terminal)).isEqualTo("FAILED");
            assertThat(jdbc.queryForList("""
                SELECT event_type FROM notification.business_event_feed WHERE booking_id = ?
                """, String.class, order.booking())).containsExactlyInAnyOrder("BOOKING_HELD", "PAYMENT_ORDER_READY",
                    "PAYMENT_CAPTURED", "BOOKING_CONFIRMED", "REFUND_REQUIRED");
            refunds.processDue();
            assertThat(refundState("pay_outbox085").status()).isEqualTo("SUBMITTED");
        }
    }

    private void publishQueuedEvents() {
        for (int batch = 0; batch < 8; batch++) outbox.publishDue();
    }

    private UUID businessEvent(UUID booking, String type) {
        return jdbc.queryForObject("SELECT event_id FROM notification.business_outbox WHERE booking_id = ? AND event_type = ?",
            UUID.class, booking, type);
    }

    private String outboxStatus(UUID event) {
        return jdbc.queryForObject("SELECT status FROM notification.business_outbox WHERE event_id = ?",
            String.class, event);
    }

    @Test
    void venueReviewAuditsDecisionsAndQueuesRetryableOwnerEmail() throws Exception {
        var fixture = checkoutOrder(false);
        var second = checkoutOrder(false);
        UUID approvedVenue = venueForBooking(fixture.booking());
        UUID rejectedVenue = venueForBooking(second.booking());
        UUID owner = bookingCustomer(fixture.booking());
        UUID reviewer = bookingCustomer(second.booking());
        jdbc.update("""
            INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
            VALUES (?, ?, 'OWNER', now(), now()), (?, ?, 'OWNER', now(), now())
            """, approvedVenue, owner, rejectedVenue, owner);
        jdbc.update("INSERT INTO venue.onboarding_reviewers (user_id) VALUES (?), (?)", reviewer, owner);
        jdbc.update("""
            UPDATE catalog.venues SET approval_state = 'IN_REVIEW', publication_state = 'DRAFT', submitted_version = version
            WHERE id IN (?, ?)
            """, approvedVenue, rejectedVenue);
        String reviewerToken = sessionToken(reviewer, "ADMIN");
        String partnerToken = sessionToken(owner, "PARTNER");
        String path = "/api/v1/admin/venues/" + approvedVenue;
        try (var client = HttpClient.newHttpClient()) {
            assertThat(reviewDecision(client, path, partnerToken, "partner", "APPROVE", 0, "VERIFIED").statusCode())
                .isEqualTo(403);
            assertThat(readPayment(client, path + "/review-history", partnerToken).statusCode()).isEqualTo(403);
            String ownerToken = sessionToken(owner, "ADMIN");
            assertThat(reviewDecision(client, path, ownerToken, "self", "APPROVE", 0, "VERIFIED").statusCode())
                .isEqualTo(403);
            assertThat(reviewDecision(client, path, reviewerToken, "approval", "APPROVE", 0, "VERIFIED").statusCode())
                .isEqualTo(200);
            assertThat(reviewDecision(client, path, reviewerToken, "approval", "APPROVE", 0, "VERIFIED").statusCode())
                .isEqualTo(200);
            assertThat(reviewDecision(client, path, reviewerToken, "stale", "SUSPEND", 0, "SAFETY_REVIEW")
                .statusCode()).isEqualTo(409);
            jdbc.update("UPDATE catalog.venues SET publication_state = 'PUBLISHED' WHERE id = ?", approvedVenue);
            var suspended = reviewDecision(client, path, reviewerToken, "suspension", "SUSPEND", 1, "SAFETY_REVIEW");
            assertThat(suspended.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(suspended.body(), "$.publicationState")).isEqualTo("WITHDRAWN");
            assertThat(JsonPath.<String>read(suspended.body(), "$.approvalState")).isEqualTo("SUSPENDED");
            assertThat(bookingState(fixture.booking())).isEqualTo("PENDING_PAYMENT");
            var rejection = reviewDecision(client, "/api/v1/admin/venues/" + rejectedVenue, reviewerToken,
                "rejection", "REJECT", 0, "MISSING_DOCUMENTS");
            assertThat(rejection.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(rejection.body(), "$.approvalState")).isEqualTo("CHANGES_REQUESTED");

            var history = readPayment(client, path + "/review-history?limit=1", reviewerToken);
            assertThat(history.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(history.body(), "$.items[0].reasonCode")).isEqualTo("SAFETY_REVIEW");
            assertThat(JsonPath.<String>read(history.body(), "$.items[0].actorId")).isEqualTo(reviewer.toString());
            assertThat(JsonPath.<String>read(history.body(), "$.items[0].previousState")).isEqualTo("APPROVED");
            Number before = JsonPath.read(history.body(), "$.nextBefore");
            assertThat(JsonPath.<List<String>>read(readPayment(client, path + "/review-history?before=" + before,
                reviewerToken).body(), "$.items[*].action")).containsExactly("VENUE_APPROVED");
        }
        assertThat(jdbc.queryForList("""
            SELECT status FROM notification.venue_decision_email WHERE recipient_id = ? ORDER BY decision_id
            """, String.class, owner)).containsExactly("PENDING", "PENDING", "PENDING");
        org.mockito.Mockito.doThrow(new org.springframework.mail.MailSendException("fixture"))
            .doNothing().when(mail).send(org.mockito.ArgumentMatchers.any(org.springframework.mail.SimpleMailMessage.class));
        venueDecisionEmails.dispatchOne();
        assertThat(jdbc.queryForList("""
            SELECT attempts FROM notification.venue_decision_email WHERE recipient_id = ?
            """, Integer.class, owner)).containsExactlyInAnyOrder(1, 0, 0);
        for (int attempt = 0; attempt < 3; attempt++) venueDecisionEmails.dispatchOne();
        assertThat(jdbc.queryForList("""
            SELECT status FROM notification.venue_decision_email WHERE recipient_id = ? ORDER BY decision_id
            """, String.class, owner)).containsExactlyInAnyOrder("PENDING", "SENT", "SENT");
        jdbc.update("""
            UPDATE notification.venue_decision_email SET next_attempt_at = clock_timestamp() - interval '1 minute'
            WHERE recipient_id = ? AND attempts = 1
            """, owner);
        for (int attempt = 0; attempt < 4; attempt++) venueDecisionEmails.dispatchOne();
        assertThat(jdbc.queryForList("""
            SELECT status FROM notification.venue_decision_email WHERE recipient_id = ? ORDER BY decision_id
            """, String.class, owner)).containsExactly("SENT", "SENT", "SENT");
        var messages = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        org.mockito.Mockito.verify(mail, org.mockito.Mockito.times(4)).send(messages.capture());
        assertThat(messages.getAllValues()).allSatisfy(message ->
            assertThat(message.getTo()).containsExactly(owner + "@example.test"));
        assertThat(messages.getAllValues()).extracting(org.springframework.mail.SimpleMailMessage::getText)
            .anySatisfy(text -> assertThat(text).contains("VENUE_SUSPENDED", "SAFETY_REVIEW"));
    }

    private HttpResponse<String> reviewDecision(HttpClient client, String path, String token, String key,
                                                String action, long version, String reason) throws Exception {
        var body = """
            {"action":"%s","expectedVersion":%d,"reasonCode":"%s"}
            """.formatted(action, version, reason);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path + "/decisions"))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .header("Idempotency-Key", key).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void adminDashboardCountsRecordsPagesDetailsAndAuditsOnlyAuthorizedReads() throws Exception {
        var fixture = checkoutOrder(true);
        var other = checkoutOrder(false);
        UUID administrator = bookingCustomer(fixture.booking());
        UUID customer = bookingCustomer(other.booking());
        String adminToken = sessionToken(administrator, "ADMIN");
        String customerToken = sessionToken(customer, "CUSTOMER");
        String path = "/api/v1/admin/dashboard";
        UUID account = jdbc.queryForObject("""
            SELECT provider_account_id FROM payment.payment_orders WHERE booking_id = ?
            """, UUID.class, fixture.booking());
        jdbc.update("""
            INSERT INTO payment.reconciliation_checks
                (subject_type, subject_id, provider_account_id, next_check_at, claim_token, finding, opened_at)
            VALUES ('ORDER', ?, ?, now(), ?, 'ORDER_REFERENCE_MISSING', now())
            """, UUID.randomUUID(), account, UUID.randomUUID());

        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, other, "evt_adminDashboard083", "pay_adminDashboard083", 1400);
            captureWorker.processDue();
            assertThat(reconciliation("evt_adminDashboard083")).isEqualTo("AMOUNT_MISMATCH");
            assertThat(readPayment(client, path, null).statusCode()).isEqualTo(401);
            assertThat(readPayment(client, path, customerToken).statusCode()).isEqualTo(403);
            assertThat(readPayment(client, path + "/bookings", customerToken).statusCode()).isEqualTo(403);
            assertThat(readPayment(client, path + "/venues?size=101", adminToken).statusCode()).isEqualTo(400);
            var response = readPayment(client, path, adminToken);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            assertCount(response.body(), "users", "SELECT count(*) FROM identity.users");
            assertCount(response.body(), "activeUsers", "SELECT count(*) FROM identity.users WHERE status = 'ACTIVE'");
            assertCount(response.body(), "venues", "SELECT count(*) FROM catalog.venues");
            assertCount(response.body(), "publishedVenues",
                "SELECT count(*) FROM catalog.venues WHERE publication_state = 'PUBLISHED'");
            assertCount(response.body(), "bookings", "SELECT count(*) FROM booking.bookings");
            assertCount(response.body(), "pendingBookings",
                "SELECT count(*) FROM booking.bookings WHERE status = 'PENDING_PAYMENT'");
            assertCount(response.body(), "openPaymentFindings", """
                SELECT count(*) FROM payment.reconciliation_checks WHERE finding IS NOT NULL AND resolved_at IS NULL
                """);
            assertCount(response.body(), "captureReviewCases", "SELECT count(*) FROM payment.capture_reconciliation");
            assertThat(JsonPath.<Integer>read(response.body(), "$.expiredHoldsAwaitingRelease")).isPositive();

            var first = readPayment(client, path + "/venues?size=1", adminToken);
            var second = readPayment(client, path + "/venues?size=1&page=1", adminToken);
            assertThat(first.statusCode()).isEqualTo(200);
            assertThat(second.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<Boolean>read(first.body(), "$.hasNext")).isTrue();
            assertThat(JsonPath.<List<String>>read(first.body(), "$.items[*].recordId")).hasSize(1)
                .doesNotContainAnyElementsOf(JsonPath.<List<String>>read(second.body(), "$.items[*].recordId"));
            var bookings = readPayment(client, path + "/bookings?size=100", adminToken);
            assertThat(bookings.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(bookings.body(), "$.items[*].recordId"))
                .contains(fixture.booking().toString(), other.booking().toString());
            var exceptions = readPayment(client, path + "/payment-exceptions?size=100", adminToken);
            assertThat(exceptions.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(exceptions.body(), "$.items[*].status"))
                .contains("ORDER_REFERENCE_MISSING", "AMOUNT_MISMATCH");
            assertThat(exceptions.body()).doesNotContain("pay_adminDashboard083", "evt_adminDashboard083");
        }
        assertThat(jdbc.queryForList("""
            SELECT section || ':' || coalesce(page::text, '-') FROM administration.dashboard_access
            WHERE actor_user_id = ? ORDER BY id
            """, String.class, administrator))
            .containsExactly("SUMMARY:-", "VENUES:0", "VENUES:1", "BOOKINGS:0", "PAYMENT_EXCEPTIONS:0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM administration.dashboard_access WHERE actor_user_id = ?",
            Integer.class, customer)).isZero();
    }

    private void assertCount(String body, String field, String query) {
        assertThat(JsonPath.<Number>read(body, "$." + field).longValue())
            .isEqualTo(jdbc.queryForObject(query, Long.class));
    }

    @Test
    void activityReportsReconcileBookingsInventoryAndVerifiedRefunds() throws Exception {
        var order = checkoutOrder(false, 5000);
        var foreign = checkoutOrder(false);
        UUID owner = bookingCustomer(order.booking());
        UUID otherOwner = bookingCustomer(foreign.booking());
        UUID venue = venueForBooking(order.booking());
        UUID foreignVenue = venueForBooking(foreign.booking());
        jdbc.update("""
            INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
            VALUES (?, ?, 'OWNER', now(), now())
            """, venue, owner);
        jdbc.update("UPDATE catalog.venues SET name = ?, time_zone = 'UTC' WHERE id = ?", "=1+1", venue);
        String ownerToken = sessionToken(owner, "PARTNER");
        String adminToken = sessionToken(otherOwner, "ADMIN");
        var day = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        String period = "?from=" + day + "&until=" + day.plusDays(4);
        String ownerPath = "/api/v1/partner/venues/" + venue + "/reports/activity";
        String adminPath = "/api/v1/admin/reports/activity";
        String payment = "pay_activity089";

        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, order, "evt_activity089", payment, 1500);
            captureWorker.processDue();
            var confirmed = readPayment(client, ownerPath + period, ownerToken);
            assertThat(confirmed.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(confirmed.body(), "$.totals.grossPaise")).isEqualTo("1500");
            assertThat(JsonPath.<Integer>read(confirmed.body(), "$.totals.confirmed")).isEqualTo(1);
            assertThat(JsonPath.<Integer>read(confirmed.body(), "$.totals.bookedSlots")).isEqualTo(1);
            assertThat(JsonPath.<Integer>read(confirmed.body(), "$.totals.bookableSlots")).isEqualTo(1);
            assertThat(JsonPath.<List<String>>read(confirmed.body(), "$.courts[*].venueId")).containsExactly(venue.toString());
            assertThat(readPayment(client, ownerPath.replace(venue.toString(), foreignVenue.toString()) + ".csv" + period,
                ownerToken).statusCode()).isEqualTo(404);
            assertThat(readPayment(client, adminPath + period, ownerToken).statusCode()).isEqualTo(403);
            assertThat(readPayment(client, adminPath + ".csv" + period, null).statusCode()).isEqualTo(401);
            assertThat(readPayment(client, ownerPath + "?from=" + day + "&until=" + day, ownerToken).statusCode())
                .isEqualTo(400);

            cancelAsCustomer(order.booking());
            publishQueuedEvents();
            refunds.processDue();
            var pending = readPayment(client, ownerPath + period, ownerToken);
            assertThat(JsonPath.<String>read(pending.body(), "$.totals.refundedPaise")).isEqualTo("0");
            makeRefundDue(payment);
            refunds.processDue();
            var cancelled = readPayment(client, ownerPath + period, ownerToken);
            assertThat(JsonPath.<Integer>read(cancelled.body(), "$.totals.cancelled")).isEqualTo(1);
            assertThat(JsonPath.<String>read(cancelled.body(), "$.totals.grossPaise")).isEqualTo("0");
            assertThat(JsonPath.<Integer>read(cancelled.body(), "$.totals.bookedSlots")).isZero();
            assertThat(JsonPath.<String>read(cancelled.body(), "$.totals.refundedPaise")).isEqualTo("750");

            var refundDay = readPayment(client, adminPath + "?from=" + day + "&until=" + day.plusDays(1)
                + "&venueId=" + venue, adminToken);
            assertThat(refundDay.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<Integer>read(refundDay.body(), "$.totals.bookings")).isZero();
            assertThat(JsonPath.<Integer>read(refundDay.body(), "$.totals.refunds")).isEqualTo(1);
            assertThat(JsonPath.<String>read(refundDay.body(), "$.totals.refundedPaise")).isEqualTo("750");
            var platform = readPayment(client, adminPath + period, adminToken);
            assertThat(platform.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(platform.body(), "$.courts[*].venueId"))
                .contains(venue.toString(), foreignVenue.toString());
            var csv = readPayment(client, adminPath + ".csv" + period + "&venueId=" + venue, adminToken);
            assertThat(csv.statusCode()).isEqualTo(200);
            assertThat(csv.headers().firstValue("Content-Type")).hasValueSatisfying(type -> assertThat(type).startsWith("text/csv"));
            assertThat(csv.headers().firstValue("Content-Disposition")).hasValue("attachment; filename=\"playslot-activity.csv\"");
            assertThat(csv.body()).contains("\"'=1+1\"").doesNotContain(foreignVenue.toString());
            assertThat(csv.body().lines().skip(1).toList()).hasSize(2).allSatisfy(row -> assertThat(row).endsWith(",1,750"));
        }
    }

    @Test
    void ownerDashboardScopesEveryMetricToTheOwnedVenue() throws Exception {
        var owned = checkoutOrder(false);
        var foreign = checkoutOrder(false);
        UUID owner = bookingCustomer(owned.booking());
        UUID foreignOwner = bookingCustomer(foreign.booking());
        UUID ownedVenue = venueForBooking(owned.booking());
        UUID foreignVenue = venueForBooking(foreign.booking());
        jdbc.update("""
            INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
            VALUES (?, ?, 'OWNER', now(), now()), (?, ?, 'OWNER', now(), now())
            """, ownedVenue, owner, foreignVenue, foreignOwner);
        UUID openSlot = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO availability.slots (id, court_id, starts_at, ends_at)
            SELECT ?, court_id, ends_at, ends_at + interval '1 hour' FROM booking.bookings WHERE id = ?
            """, openSlot, owned.booking());
        String token = sessionToken(owner, "PARTNER");
        String ownPath = "/api/v1/partner/venues/" + ownedVenue + "/dashboard";
        String foreignPath = "/api/v1/partner/venues/" + foreignVenue + "/dashboard";
        try (var client = HttpClient.newHttpClient()) {
            var zone = java.time.ZoneOffset.UTC;
            var openStart = jdbc.queryForObject("SELECT starts_at FROM availability.slots WHERE id = ?",
                java.time.OffsetDateTime.class, openSlot).toInstant();
            var court = jdbc.queryForObject("SELECT court_id FROM availability.slots WHERE id = ?", UUID.class, openSlot);
            String day = openStart.minus(Duration.ofHours(1)).atZone(zone).toLocalDate().toString();
            String calendar = ownPath.replace("/dashboard", "/calendar") + "?date=" + day;
            assertThat(calendarStates(readPayment(client, calendar, token))).contains("HELD");
            assertThat(calendarStates(readPayment(client, calendar + "&days=7", token)))
                .containsExactly("HELD", "AVAILABLE");
            assertThat(readPayment(client, calendar + "&days=2", token).statusCode()).isEqualTo(400);
            assertThat(readPayment(client, calendar.replace(ownedVenue.toString(), foreignVenue.toString()), token)
                .statusCode()).isEqualTo(404);
            captureEvent(client, owned, "evt_dashboardOwn081", "pay_dashboardOwn081", 1500);
            captureEvent(client, foreign, "evt_dashboardOther081", "pay_dashboardOther081", 1500);
            captureWorker.processDue();
            assertThat(bookingState(foreign.booking())).isEqualTo("CONFIRMED");
            var result = readPayment(client, ownPath, token);
            assertThat(result.statusCode()).isEqualTo(200);
            assertThat(result.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(JsonPath.<String>read(result.body(), "$.grossBookingValuePaise")).isEqualTo("1500");
            assertThat(JsonPath.<Integer>read(result.body(), "$.bookedSlots")).isEqualTo(1);
            assertThat(JsonPath.<Integer>read(result.body(), "$.bookableSlots")).isEqualTo(2);
            assertThat(JsonPath.<Integer>read(result.body(), "$.courts[0].reservations")).isEqualTo(1);
            assertThat(JsonPath.<List<String>>read(result.body(), "$.upcoming[*].bookingId"))
                .containsExactly(owned.booking().toString());
            assertThat(readPayment(client, foreignPath, token).statusCode()).isEqualTo(404);
            assertThat(readPayment(client, ownPath, null).statusCode()).isEqualTo(401);
            String outsiderToken = sessionToken(foreignOwner, "CUSTOMER");
            assertThat(readPayment(client, ownPath, outsiderToken).statusCode()).isEqualTo(403);
            assertThat(calendarStates(readPayment(client, calendar + "&days=7", token)))
                .containsExactly("BOOKED", "AVAILABLE");
            String closures = ownPath.replace("/dashboard", "/closures");
            assertThat(createCalendarBlock(client, closures, outsiderToken, court, openStart).statusCode()).isEqualTo(403);
            String foreignClosures = foreignPath.replace("/dashboard", "/closures");
            UUID foreignCourt = jdbc.queryForObject("SELECT court_id FROM booking.bookings WHERE id = ?",
                UUID.class, foreign.booking());
            assertThat(createCalendarBlock(client, foreignClosures, token, foreignCourt, openStart).statusCode())
                .isEqualTo(404);
            assertThat(createCalendarBlock(client, closures, token, court, openStart.minus(Duration.ofHours(1)))
                .statusCode()).isEqualTo(409);
            var blocked = createCalendarBlock(client, closures, token, court, openStart);
            assertThat(blocked.statusCode()).isEqualTo(201);
            assertThat(calendarStates(readPayment(client, calendar + "&days=7", token)))
                .containsExactly("BOOKED", "BLOCKED");
            var reportDay = openStart.minus(Duration.ofHours(1)).atZone(zone).toLocalDate();
            String report = ownPath.replace("/dashboard", "/reports/activity")
                + "?from=" + reportDay + "&until=" + reportDay.plusDays(2);
            assertOccupancy(readPayment(client, report, token), 1, 1);
            String closure = JsonPath.read(blocked.body(), "$.id");
            var remove = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + closures + "/" + closure))
                .header("Authorization", "Bearer " + token).DELETE().build();
            assertThat(client.send(remove, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(204);
            assertThat(calendarStates(readPayment(client, calendar + "&days=7", token)))
                .containsExactly("BOOKED", "AVAILABLE");
            assertOccupancy(readPayment(client, report, token), 1, 2);
            jdbc.update("""
                INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
                VALUES (?, ?, 'MANAGER', now(), now())
                """, ownedVenue, foreignOwner);
            String manager = sessionToken(foreignOwner, "PARTNER");
            assertThat(readPayment(client, ownPath, manager).statusCode()).isEqualTo(404);
            assertThat(readPayment(client, report.replace("/activity?", "/activity.csv?"), manager).statusCode())
                .isEqualTo(404);
        }
    }

    private static void assertOccupancy(HttpResponse<String> report, int booked, int bookable) {
        assertThat(report.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<Integer>read(report.body(), "$.totals.bookedSlots")).isEqualTo(booked);
        assertThat(JsonPath.<Integer>read(report.body(), "$.totals.bookableSlots")).isEqualTo(bookable);
        assertThat(JsonPath.<Integer>read(report.body(), "$.courts[0].totals.bookedSlots")).isEqualTo(booked);
        assertThat(JsonPath.<Integer>read(report.body(), "$.courts[0].totals.bookableSlots")).isEqualTo(bookable);
    }

    private static List<String> calendarStates(HttpResponse<String> calendar) {
        assertThat(calendar.statusCode()).isEqualTo(200);
        return JsonPath.read(calendar.body(), "$.courts[*].sessions[*].status");
    }

    private HttpResponse<String> createCalendarBlock(HttpClient client, String path, String token, UUID court,
                                                      Instant start) throws Exception {
        String body = """
            {"courtId":"%s","startsAt":"%s","endsAt":"%s","reason":"Fixture maintenance"}
            """.formatted(court, start, start.plus(Duration.ofHours(1)));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private UUID venueForBooking(UUID booking) {
        return jdbc.queryForObject("""
            SELECT c.venue_id FROM booking.bookings b JOIN catalog.courts c ON c.id = b.court_id WHERE b.id = ?
            """, UUID.class, booking);
    }

    @Test
    void returnsVerifiedReceiptAndScopesPaymentHistoryAndCursors() throws Exception {
        var paid = checkoutOrder(false, 5000);
        UUID customer = bookingCustomer(paid.booking());
        var pending = checkoutOrder(false, 10000, customer);
        var other = checkoutOrder(false);
        UUID outsider = bookingCustomer(other.booking());
        String ownerToken = sessionToken(customer, "CUSTOMER");
        String outsiderToken = sessionToken(outsider, "CUSTOMER");
        String payment = "pay_receipt079";
        String uri = "/api/v1/bookings/" + paid.booking() + "/receipt";

        try (var client = HttpClient.newHttpClient()) {
            assertThat(readPayment(client, uri, ownerToken).statusCode()).isEqualTo(404);
            captureEvent(client, paid, "evt_capture_ps079", payment, 1500);
            captureWorker.processDue();
            var original = readPayment(client, uri, ownerToken);
            assertThat(original.statusCode()).isEqualTo(200);
            assertThat(original.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(original.body()).doesNotContain(payment, paid.reference());
            assertThat(JsonPath.<Integer>read(original.body(), "$.summary.capturedPaise")).isEqualTo(1500);
            assertThat(JsonPath.<Integer>read(original.body(), "$.summary.netPaidPaise")).isEqualTo(1500);
            assertThat(JsonPath.<String>read(original.body(), "$.summary.currency")).isEqualTo("INR");
            assertThat(JsonPath.<String>read(original.body(), "$.summary.verifiedAt")).endsWith("Z");
            assertThat(readPayment(client, uri, outsiderToken).statusCode()).isEqualTo(404);
            assertThat(readPayment(client, uri, null).statusCode()).isEqualTo(401);

            String history = "/api/v1/me/payments?limit=1";
            var first = readPayment(client, history, ownerToken);
            assertThat(first.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(first.body(), "$.items[0].bookingId")).isEqualTo(pending.booking().toString());
            assertThat(JsonPath.<Object>read(first.body(), "$.items[0].receipt")).isNull();
            String cursor = JsonPath.read(first.body(), "$.nextCursor");
            var second = readPayment(client, history + "&cursor=" + cursor, ownerToken);
            assertThat(second.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(second.body(), "$.items[0].bookingId")).isEqualTo(paid.booking().toString());
            assertThat(JsonPath.<Object>read(second.body(), "$.nextCursor")).isNull();
            assertThat(readPayment(client, history + "&cursor=" + cursor, outsiderToken).statusCode()).isEqualTo(400);

            assertThat(readPayment(client, "/api/v1/admin/payments", outsiderToken).statusCode()).isEqualTo(403);
            var admin = readPayment(client, "/api/v1/admin/payments?limit=100", sessionToken(outsider, "ADMIN"));
            assertThat(admin.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(admin.body(), "$.items[*].bookingId"))
                .contains(paid.booking().toString(), pending.booking().toString(), other.booking().toString());

            cancelAsCustomer(paid.booking());
            publishQueuedEvents();
            refunds.processDue();
            assertThat(JsonPath.<Integer>read(readPayment(client, uri, ownerToken).body(), "$.summary.refundedPaise"))
                .isZero();
            makeRefundDue(payment);
            refunds.processDue();
            var refunded = readPayment(client, uri, ownerToken);
            assertThat(refunded.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(refunded.body(), "$.receiptId"))
                .isEqualTo(JsonPath.<String>read(original.body(), "$.receiptId"));
            assertThat(JsonPath.<Integer>read(refunded.body(), "$.summary.capturedPaise")).isEqualTo(1500);
            assertThat(JsonPath.<Integer>read(refunded.body(), "$.summary.refundedPaise")).isEqualTo(750);
            assertThat(JsonPath.<Integer>read(refunded.body(), "$.summary.netPaidPaise")).isEqualTo(750);
        }
    }

    private HttpResponse<String> readPayment(HttpClient client, String path, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(java.time.Duration.ofSeconds(30));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private String sessionToken(UUID user, String role) {
        UUID session = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO identity.user_roles (user_id, role_code, created_at, updated_at)
            VALUES (?, ?, now(), now()) ON CONFLICT DO NOTHING
            """, user, role);
        jdbc.update("""
            INSERT INTO identity.refresh_sessions (id, user_id, issued_at, idle_expires_at, absolute_expires_at)
            VALUES (?, ?, now(), now() + interval '1 hour', now() + interval '1 day')
            """, session, user);
        return accessTokens.issue(user, session, Instant.now());
    }

    private UUID bookingCustomer(UUID booking) {
        return jdbc.queryForObject("SELECT customer_user_id FROM booking.bookings WHERE id = ?", UUID.class, booking);
    }

    @Test
    void detectsPendingAndInconsistentPaymentsAndResolvesRefundAlert() throws Exception {
        var pending = checkoutOrder(false);
        var captured = checkoutOrder(false);
        String payment = "pay_reconcile078";
        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, captured, "evt_capture_ps078", payment, 1500);
            captureWorker.processDue();
        }
        assertThat(bookingState(captured.booking())).isEqualTo("CONFIRMED");
        var attempt = jdbc.queryForObject("SELECT id FROM payment.payment_attempts WHERE provider_payment_id = ?",
            UUID.class, payment);
        var order = jdbc.queryForObject("SELECT id FROM payment.payment_orders WHERE booking_id = ?",
            UUID.class, pending.booking());
        var refund = UUID.randomUUID();
        jdbc.update("""
            UPDATE payment.payment_orders SET created_at = now() - interval '20 minutes',
                updated_at = now() - interval '20 minutes' WHERE id = ?
            """, order);
        jdbc.update("""
            UPDATE payment.payment_attempts SET created_at = now() - interval '20 minutes',
                updated_at = now() - interval '20 minutes' WHERE id = ?
            """, attempt);
        jdbc.update("""
            INSERT INTO payment.refunds (id, payment_attempt_id, provider_account_id, operation_id, decision_id,
                provider_refund_id, reason_code, amount_paise, currency, captured_paise, status, created_at, updated_at)
            SELECT ?, id, provider_account_id, ?, ?, 'rfnd_reconcile078', 'BOOKING_CANCELLED', 750, 'INR', 1500,
                'SUBMITTED', now() - interval '20 minutes', now() - interval '20 minutes'
            FROM payment.payment_attempts WHERE id = ?
            """, refund, UUID.randomUUID(), UUID.randomUUID(), attempt);
        fakeOrders.paymentStates.put(payment,
            new PaymentStateLookup.Payment(captured.reference(), 1600, "INR", PaymentStateLookup.State.CAPTURED, 0));
        fakeOrders.refundStates.put("rfnd_reconcile078", RefundProvider.State.SUBMITTED);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(reconciliation::reconcileDue);
            var second = executor.submit(reconciliation::reconcileDue);
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        }
        assertThat(openFinding(order)).isEqualTo("PAYMENT_PENDING");
        assertThat(openFinding(attempt)).isEqualTo("AMOUNT_OR_CURRENCY_MISMATCH");
        assertThat(openFinding(refund)).isEqualTo("REFUND_PENDING");
        assertThat(refundAlerts("REFUND_PENDING")).isEqualTo(1);
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/api/v1/admin/payments/reconciliation/alerts")).GET().build();
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
        }
        var context = SecurityContextHolder.createEmptyContext();
        var principal = Jwt.withTokenValue("fixture").header("alg", "HS256").subject(UUID.randomUUID().toString()).build();
        SecurityContextHolder.setContext(context);
        try {
            context.setAuthentication(new JwtAuthenticationToken(principal, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
            assertThatThrownBy(reconciliationAlerts::openAlerts).isInstanceOf(AccessDeniedException.class);
            context.setAuthentication(new JwtAuthenticationToken(principal, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
            assertThat(reconciliationAlerts.openAlerts()).anySatisfy(alert -> {
                assertThat(alert.subject()).isEqualTo("REFUND");
                assertThat(alert.finding()).isEqualTo("REFUND_PENDING");
                assertThat(alert.count()).isEqualTo(1);
            });
        } finally {
            SecurityContextHolder.clearContext();
        }

        fakeOrders.refundStates.put("rfnd_reconcile078", RefundProvider.State.SUCCEEDED);
        fakeOrders.paymentStates.remove(payment);
        makeReconciliationDue(attempt, refund);
        reconciliation.reconcileDue();
        assertThat(openFinding(attempt)).isEqualTo("AMOUNT_OR_CURRENCY_MISMATCH");
        assertThat(openFinding(refund)).isEqualTo("REFUND_STATE_MISMATCH");
        assertThat(refundAlerts("REFUND_STATE_MISMATCH")).isEqualTo(1);
        assertThat(refundState(payment)).isEqualTo(new RefundState(750, "SUBMITTED"));

        // The normal refund workflow owns state changes. Reconciliation only inspects its outcome.
        jdbc.update("UPDATE payment.refunds SET status = 'SUCCEEDED', verified_at = created_at WHERE id = ?", refund);
        fakeOrders.paymentStates.put(payment,
            new PaymentStateLookup.Payment(captured.reference(), 1500, "INR", PaymentStateLookup.State.CAPTURED, 750));
        makeReconciliationDue(attempt, refund);
        reconciliation.reconcileDue();
        assertThat(openFinding(refund)).isNull();
        assertThat(openFinding(attempt)).isNull();
        assertThat(jdbc.queryForObject("""
            SELECT resolved_at IS NOT NULL FROM payment.reconciliation_checks WHERE subject_id = ?
            """, Boolean.class, refund)).isTrue();
    }

    private void makeReconciliationDue(UUID attempt, UUID refund) {
        jdbc.update("UPDATE payment.reconciliation_checks SET next_check_at = now() WHERE subject_id IN (?, ?)",
            attempt, refund);
    }

    private String openFinding(UUID subject) {
        return jdbc.queryForObject("""
            SELECT CASE WHEN resolved_at IS NULL THEN finding END
            FROM payment.reconciliation_checks WHERE subject_id = ?
            """, String.class, subject);
    }

    private double refundAlerts(String finding) {
        return metrics.get("playslot.payment.reconciliation.alerts").tags("subject", "REFUND", "finding", finding)
            .counter().count();
    }

    @Test
    void processesFullAndPartialCancellationRefundsAndReusesOperationAfterTimeout() throws Exception {
        var full = checkoutOrder(false);
        var partial = checkoutOrder(false, 5000);
        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, full, "evt_full_ps077", "pay_full077", 1500);
            captureEvent(client, partial, "evt_partial_ps077", "pay_partial077", 1500);
            captureWorker.processDue();
        }
        assertThat(bookingState(full.booking())).isEqualTo("CONFIRMED");
        assertThat(bookingState(partial.booking())).isEqualTo("CONFIRMED");
        cancelAsCustomer(full.booking());
        cancelAsCustomer(partial.booking());

        publishQueuedEvents();
        refunds.processDue();
        assertThat(refundState("pay_full077")).isEqualTo(new RefundState(1500, "FAILED"));
        assertThat(refundState("pay_partial077")).isEqualTo(new RefundState(750, "UNKNOWN"));

        makeRefundDue("pay_partial077");
        refunds.processDue();
        assertThat(refundState("pay_partial077")).isEqualTo(new RefundState(750, "SUBMITTED"));

        makeRefundDue("pay_partial077");
        refunds.processDue();
        refunds.processDue();
        assertThat(refundState("pay_partial077")).isEqualTo(new RefundState(750, "SUCCEEDED"));
        var submitted = fakeOrders.refundOperations.get("pay_partial077");
        assertThat(submitted).hasSize(2);
        assertThat(submitted.getFirst()).isEqualTo(submitted.getLast());
        assertThat(fakeOrders.refundOperations.get("pay_full077")).hasSize(1);
    }

    private void cancelAsCustomer(UUID booking) {
        UUID actor = bookingCustomer(booking);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(
            Jwt.withTokenValue("fixture").header("alg", "HS256").subject(actor.toString()).build(),
            List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        SecurityContextHolder.setContext(context);
        try {
            assertThat(cancellations.cancel(actor, booking, "refund-fixture", CancelBooking.Reason.CUSTOMER_REQUEST)
                .refundRequested()).isTrue();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private RefundState refundState(String payment) {
        var found = jdbc.query("""
            SELECT r.amount_paise, r.status FROM payment.refunds r JOIN payment.payment_attempts a
                ON a.id = r.payment_attempt_id WHERE a.provider_payment_id = ?
            """, (row, index) -> new RefundState(row.getLong(1), row.getString(2)), payment);
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private void makeRefundDue(String payment) {
        jdbc.update("""
            UPDATE payment.refunds r SET next_dispatch_at = now()
            FROM payment.payment_attempts a WHERE a.id = r.payment_attempt_id AND a.provider_payment_id = ?
            """, payment);
    }

    private record RefundState(long amount, String status) {}

    @Test
    void verifiedCaptureConfirmsOnceAndMismatchedAmountDoesNotConfirm() throws Exception {
        var timely = checkoutOrder(false);
        var mismatch = checkoutOrder(false);
        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, timely, "evt_timely_ps076", "pay_timely076", 1500);
            captureEvent(client, timely, "evt_replay_ps076", "pay_timely076", 1500);
            captureEvent(client, mismatch, "evt_mismatch_ps076", "pay_mismatch076", 1499);
            captureWorker.processDue();
        }
        assertThat(bookingState(timely.booking())).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("""
            SELECT kind FROM booking.court_claims WHERE booking_id = ? AND released_at IS NULL
            """, String.class, timely.booking())).isEqualTo("BOOKED");
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM booking.capture_applications WHERE booking_id = ?
            """, Integer.class, timely.booking())).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM booking.outbox_events
            WHERE booking_id = ? AND event_type = 'BOOKING_CONFIRMED'
            """, Integer.class, timely.booking())).isEqualTo(1);
        assertThat(bookingState(mismatch.booking())).isEqualTo("PENDING_PAYMENT");
        assertThat(reconciliation("evt_mismatch_ps076")).isEqualTo("AMOUNT_MISMATCH");
    }

    @Test
    void lateCaptureRacingExpiryQueuesReconciliationAndPreservesReplacementClaim() throws Exception {
        var expired = checkoutOrder(true);
        try (var client = HttpClient.newHttpClient(); var workers = Executors.newFixedThreadPool(2)) {
            captureEvent(client, expired, "evt_late_ps076", "pay_late076", 1500);
            var start = new CountDownLatch(1);
            var confirm = workers.submit(() -> {
                assertThat(start.await(15, TimeUnit.SECONDS)).isTrue();
                captureWorker.processDue();
                return true;
            });
            var expire = workers.submit(() -> {
                assertThat(start.await(15, TimeUnit.SECONDS)).isTrue();
                return expiry.expireNext();
            });
            start.countDown();
            confirm.get(30, TimeUnit.SECONDS);
            expire.get(30, TimeUnit.SECONDS);
            assertThat(bookingState(expired.booking())).isEqualTo("EXPIRED");
            assertThat(reconciliation("evt_late_ps076")).isEqualTo("HOLD_UNAVAILABLE");

            UUID replacement = UUID.randomUUID();
            jdbc.update("""
                INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at)
                SELECT ?, court_id, 'MAINTENANCE', starts_at, ends_at FROM booking.bookings WHERE id = ?
                """, replacement, expired.booking());
            captureEvent(client, expired, "evt_late_replay076", "pay_late076", 1500);
            captureWorker.processDue();
            assertThat(jdbc.queryForList("""
                SELECT c.id FROM booking.court_claims c JOIN booking.bookings b ON b.court_id = c.court_id
                WHERE b.id = ? AND c.released_at IS NULL
                """, UUID.class, expired.booking())).containsExactly(replacement);
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking.capture_applications WHERE booking_id = ?
                """, Integer.class, expired.booking())).isZero();
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM payment.capture_reconciliation r JOIN payment.payment_attempts a
                    ON a.id = r.payment_attempt_id WHERE a.provider_payment_id = 'pay_late076'
                """, Integer.class)).isEqualTo(1);
        }
    }

    private CaptureOrder checkoutOrder(boolean expired) {
        return checkoutOrder(expired, 10000);
    }

    private CaptureOrder checkoutOrder(boolean expired, int refundBasisPoints) {
        return checkoutOrder(expired, refundBasisPoints, UUID.randomUUID());
    }

    private CaptureOrder checkoutOrder(boolean expired, int refundBasisPoints, UUID owner) {
        UUID booking = booking(expired, refundBasisPoints, owner);
        jdbc.update("""
            INSERT INTO payment.provider_accounts (id, provider_code, merchant_reference)
            VALUES (?, 'RAZORPAY', 'rzp_test_fixture') ON CONFLICT (provider_code, merchant_reference) DO NOTHING
            """, UUID.randomUUID());
        String orderRef = "order_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
            INSERT INTO payment.payment_orders
                (id, booking_id, provider_account_id, order_operation_id, provider_order_id, amount_paise, status)
            SELECT ?, ?, id, ?, ?, 1500, 'ORDER_READY'
            FROM payment.provider_accounts WHERE provider_code = 'RAZORPAY' AND merchant_reference = 'rzp_test_fixture'
            """, UUID.randomUUID(), booking, UUID.randomUUID(), orderRef);
        return new CaptureOrder(booking, orderRef);
    }

    private void captureEvent(HttpClient client, CaptureOrder order, String eventId, String payment, long amount)
            throws Exception {
        fakeOrders.captures.put(payment, new CaptureLookup.Verified(payment, order.reference(), amount, "INR", 0));
        String body = webhookBody("payment.captured").replace("pay_fixture", payment)
            .replace("order_shared", order.reference());
        assertThat(sendWebhook(client, eventId, body, sign(body, "fixture-webhook"))).isEqualTo(204);
    }

    private String bookingState(UUID booking) {
        return jdbc.queryForObject("SELECT status FROM booking.bookings WHERE id = ?", String.class, booking);
    }

    private String reconciliation(String event) {
        return jdbc.queryForObject("SELECT reason_code FROM payment.capture_reconciliation WHERE provider_event_id = ?",
            String.class, event);
    }

    private record CaptureOrder(UUID booking, String reference) {}

    @Test
    void failedPaymentDeliveryNeverConfirmsOrDowngradesTheBooking() throws Exception {
        var order = checkoutOrder(false);
        String failure = webhookBody("payment.failed").replace("pay_fixture", "pay_failed080")
            .replace("order_shared", order.reference());
        String before = "evt_failed_before_capture080";
        try (var client = HttpClient.newHttpClient()) {
            String signature = sign(failure, "fixture-webhook");
            assertThat(sendWebhook(client, before, failure, signature)).isEqualTo(204);
            assertThat(sendWebhook(client, before, failure, signature)).isEqualTo(204);
            captureWorker.processDue();

            assertThat(bookingState(order.booking())).isEqualTo("PENDING_PAYMENT");
            assertThat(attemptCount("pay_failed080")).isZero();
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM payment.payment_events
                WHERE provider_event_id = ? AND event_type = 'payment.failed'
                """, Integer.class, before)).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                SELECT status FROM payment.payment_orders WHERE booking_id = ?
                """, String.class, order.booking())).isEqualTo("ORDER_READY");

            captureEvent(client, order, "evt_success_after_failure080", "pay_success080", 1500);
            captureWorker.processDue();
            assertThat(sendWebhook(client, "evt_failed_after_capture080", failure, signature)).isEqualTo(204);
            captureWorker.processDue();
            assertThat(bookingState(order.booking())).isEqualTo("CONFIRMED");
            assertThat(attemptCount("pay_success080")).isEqualTo(1);
            assertThat(attemptCount("pay_failed080")).isZero();
        }
    }

    @Test
    void providerTimeoutDefersCaptureAndRetryExhaustionOpensReview() throws Exception {
        var recovering = checkoutOrder(false);
        var exhausted = checkoutOrder(false);
        String retryableEvent = "evt_provider_recovery080";
        String exhaustedEvent = "evt_provider_exhaustion080";
        String recoveringPayment = "pay_providerRecovery080";
        String exhaustedPayment = "pay_providerExhaustion080";
        fakeOrders.unavailableCaptures.addAll(List.of(recoveringPayment, exhaustedPayment));
        try (var client = HttpClient.newHttpClient()) {
            captureEvent(client, recovering, retryableEvent, recoveringPayment, 1500);
            captureEvent(client, exhausted, exhaustedEvent, exhaustedPayment, 1500);
            jdbc.update("""
                UPDATE payment.payment_events SET verification_attempts = 11 WHERE provider_event_id = ?
                """, exhaustedEvent);
            captureWorker.processDue();

            assertThat(bookingState(recovering.booking())).isEqualTo("PENDING_PAYMENT");
            assertThat(bookingState(exhausted.booking())).isEqualTo("PENDING_PAYMENT");
            assertThat(attemptCount(recoveringPayment)).isZero();
            assertThat(attemptCount(exhaustedPayment)).isZero();
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM payment.payment_events WHERE provider_event_id = ? AND status = 'RECEIVED'
                    AND verification_attempts = 1 AND next_verification_at > now()
                """, Integer.class, retryableEvent)).isEqualTo(1);
            assertThat(reconciliation(exhaustedEvent)).isEqualTo("VERIFICATION_UNRESOLVED");
            assertThat(jdbc.queryForObject("""
                SELECT status FROM payment.payment_events WHERE provider_event_id = ?
                """, String.class, exhaustedEvent)).isEqualTo("REJECTED");

            fakeOrders.unavailableCaptures.remove(recoveringPayment);
            jdbc.update("UPDATE payment.payment_events SET next_verification_at = now() WHERE provider_event_id = ?",
                retryableEvent);
            captureWorker.processDue();
            captureWorker.processDue();
            assertThat(bookingState(recovering.booking())).isEqualTo("CONFIRMED");
            assertThat(attemptCount(recoveringPayment)).isEqualTo(1);
            assertThat(bookingState(exhausted.booking())).isEqualTo("PENDING_PAYMENT");
        } finally {
            fakeOrders.unavailableCaptures.removeAll(List.of(recoveringPayment, exhaustedPayment));
        }
    }

    private int attemptCount(String paymentId) {
        return jdbc.queryForObject("SELECT count(*) FROM payment.payment_attempts WHERE provider_payment_id = ?",
            Integer.class, paymentId);
    }

    @Test
    void webhookRequiresSignatureOverExactBytesAndMatchingAccount() throws Exception {
        String body = webhookBody("payment.captured");
        try (var client = HttpClient.newHttpClient()) {
            String signature = sign(body, "fixture-webhook");
            assertThat(sendWebhook(client, "evt_changed_bytes", body + " ", signature)).isEqualTo(401);
            assertThat(sendWebhook(client, "evt_unsigned", body, null)).isEqualTo(401);
            assertThat(sendWebhook(client, "evt_bad_signature", body, "invalid")).isEqualTo(401);
            String wrongAccount = body.replace("acc_fixture", "acc_different");
            assertThat(sendWebhook(client, "evt_wrong_account", wrongAccount, sign(wrongAccount, "fixture-webhook")))
                .isEqualTo(401);
            assertThat(sendWebhook(client, "evt_invalid_json", "{", sign("{", "fixture-webhook"))).isEqualTo(400);
            String duplicateField = body.replace("\"event\":", "\"event\":\"order.paid\",\"event\":");
            assertThat(sendWebhook(client, "evt_duplicate_field", duplicateField, sign(duplicateField, "fixture-webhook")))
                .isEqualTo(400);
            String oversized = body + " ".repeat(256 * 1024);
            assertThat(sendWebhook(client, "evt_oversized", oversized, sign(oversized, "fixture-webhook"))).isEqualTo(400);
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM payment.payment_events WHERE provider_event_id IN (
                    'evt_changed_bytes','evt_unsigned','evt_bad_signature','evt_wrong_account',
                    'evt_invalid_json','evt_duplicate_field','evt_oversized')
                """, Integer.class)).isZero();
        }
    }

    @Test
    void webhookAcknowledgesReplaysAndQueuesOutOfOrderEvidence() throws Exception {
        var order = order();
        String capture = webhookBody("payment.captured");
        String authorized = webhookBody("payment.authorized");
        try (var client = HttpClient.newHttpClient(); var workers = Executors.newFixedThreadPool(2)) {
            String signature = sign(capture, "fixture-webhook");
            var first = workers.submit(() -> sendWebhook(client, "evt_capture_ps075", capture, signature));
            var second = workers.submit(() -> sendWebhook(client, "evt_capture_ps075", capture, signature));
            assertThat(List.of(first.get(25, TimeUnit.SECONDS), second.get(25, TimeUnit.SECONDS)))
                .containsExactly(204, 204);
            assertThat(sendWebhook(client, "evt_authorized_ps075", authorized, sign(authorized, "fixture-previous")))
                .isEqualTo(204);
            assertThat(sendWebhook(client, "evt_capture_ps075", authorized, sign(authorized, "fixture-webhook")))
                .isEqualTo(204);
            assertThat(sendWebhook(client, "evt_capture_ps075", authorized, sign(authorized, "fixture-webhook")))
                .isEqualTo(204);
            String ignored = webhookBody("payment.pending");
            assertThat(sendWebhook(client, "evt_ignored_ps075", ignored, sign(ignored, "fixture-webhook")))
                .isEqualTo(204);
        }
        assertThat(jdbc.queryForList("""
            SELECT event_type FROM payment.payment_events
            WHERE provider_event_id IN ('evt_capture_ps075','evt_authorized_ps075') AND status = 'RECEIVED'
              AND provider_order_id = 'order_shared' AND provider_payment_id = 'pay_fixture'
            """, String.class)).containsExactlyInAnyOrder("payment.captured", "payment.authorized");
        assertThat(jdbc.queryForObject("""
            SELECT body_sha256 FROM payment.payment_events WHERE provider_event_id = 'evt_capture_ps075'
            """, byte[].class)).isEqualTo(MessageDigest.getInstance("SHA-256").digest(capture.getBytes(StandardCharsets.UTF_8)));
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM payment.payment_event_conflicts WHERE provider_event_id = 'evt_capture_ps075'
            """, Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM payment.payment_events WHERE provider_event_id = 'evt_ignored_ps075'
              AND status = 'IGNORED' AND processed_at IS NOT NULL
            """, Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM payment.payment_orders WHERE id = ?", String.class, order.id()))
            .isEqualTo("ORDER_READY");
        assertThat(jdbc.queryForObject("SELECT status FROM booking.bookings WHERE id = ?", String.class, order.booking()))
            .isEqualTo("PENDING_PAYMENT");
    }

    private int sendWebhook(HttpClient client, String eventId, String body, String signature) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/webhooks/razorpay"))
            .header("Content-Type", "application/json").header("X-Razorpay-Event-Id", eventId)
            .timeout(java.time.Duration.ofSeconds(20)).POST(HttpRequest.BodyPublishers.ofString(body));
        if (signature != null) request.header("X-Razorpay-Signature", signature);
        return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static String webhookBody(String type) {
        return """
            { "entity": "event", "account_id": "acc_fixture", "event": "%s",
              "payload": {"payment":{"entity":{"id":"pay_fixture", "order_id":"order_shared",
                "email":"fixture@example.test","card":{"last4":"0000"}}}} }
            """.formatted(type);
    }

    private static String sign(String body, String secret) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void createsAndReplaysSandboxOrderFromStoredBookingTotal() {
        UUID booking = booking();
        UUID actor = jdbc.queryForObject("SELECT customer_user_id FROM booking.bookings WHERE id = ?", UUID.class, booking);
        var authentication = new JwtAuthenticationToken(
            Jwt.withTokenValue("fixture").header("alg", "HS256").subject(actor.toString()).build(),
            List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        try {
            int before = fakeOrders.requests.get();
            var order = sandboxOrders.request(actor, booking, "first");
            assertThat(order.amountPaise()).isEqualTo(1500);
            assertThat(order.status()).isEqualTo("ORDER_READY");
            assertThat(order.checkout().checkoutKeyId()).isEqualTo("rzp_test_fixture");
            assertThat(sandboxOrders.request(actor, booking, "retry")).isEqualTo(order);
            assertThat(sandboxOrders.read(actor, booking, order.paymentId())).isEqualTo(order);
            assertThat(fakeOrders.requests.get()).isEqualTo(before + 1);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void recordsMultipleAttemptsAndRefundsWithScopedProviderIdentifiers() {
        var first = order();
        var second = order();
        event(first.account(), "evt_shared", new byte[32]);
        event(second.account(), "evt_shared", new byte[32]);
        UUID captured = capture(first, "pay_shared");
        UUID otherCapture = capture(second, "pay_shared");
        jdbc.update("""
            INSERT INTO payment.payment_attempts
                (id, order_id, provider_account_id, provider_payment_id, amount_paise, currency, status, observed_at)
            VALUES (?, ?, ?, 'pay_failed', 1500, 'INR', 'FAILED', now())
            """, UUID.randomUUID(), first.id(), first.account());
        refund(first, captured, UUID.randomUUID(), UUID.randomUUID(), "rfnd_shared", 500, "INR", 1500);
        refund(second, otherCapture, UUID.randomUUID(), UUID.randomUUID(), "rfnd_shared", 1500, "INR", 1500);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment.payment_attempts WHERE order_id = ?",
            Integer.class, first.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM payment.payment_events WHERE provider_event_id = 'evt_shared'
            """, Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM information_schema.columns
            WHERE table_schema = 'payment'
              AND (column_name ~ '(card|cvv|cvc|payload|signature)' OR column_name = 'pan')
            """, Integer.class)).isZero();
    }

    @Test
    void simultaneousDeliveryKeepsOneReceiptWithoutOverwritingEvidence() throws Exception {
        UUID account = account();
        String eventId = "evt_simultaneous";
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> concurrentEvent(account, eventId, ready, start));
            var second = workers.submit(() -> concurrentEvent(account, eventId, ready, start));
            boolean bothReady = ready.await(20, TimeUnit.SECONDS);
            start.countDown();
            assertThat(bothReady).isTrue();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(0, 1);
        }

        byte[] differentDigest = new byte[32];
        differentDigest[0] = 1;
        assertThat(event(account, eventId, differentDigest)).isZero();
        assertThat(jdbc.queryForObject("""
            SELECT body_sha256 FROM payment.payment_events WHERE provider_account_id = ? AND provider_event_id = ?
            """, byte[].class, account, eventId)).isEqualTo(new byte[32]);
        rejected("23514", () -> jdbc.update("""
            UPDATE payment.payment_events SET body_sha256 = ? WHERE provider_account_id = ? AND provider_event_id = ?
            """, differentDigest, account, eventId));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "duplicate-order", "duplicate-payment", "duplicate-event", "duplicate-refund",
        "duplicate-decision", "duplicate-operation", "wrong-account", "wrong-currency",
        "non-captured", "refund-exceeds-capture", "missing-verification", "bad-digest"
    })
    void rejectsInvalidProviderAndRefundRecords(String scenario) {
        var order = order();
        UUID capture = capture(order, "pay_captured");
        UUID decision = UUID.randomUUID();
        UUID operation = UUID.randomUUID();
        refund(order, capture, operation, decision, "rfnd_first", 500, "INR", 1500);
        switch (scenario) {
            case "duplicate-order" -> rejected("23505", () -> insertOrder(order.booking(), order.account()));
            case "duplicate-payment" -> rejected("23505", () -> capture(order, "pay_captured"));
            case "duplicate-event" -> {
                event(order.account(), "evt_duplicate", new byte[32]);
                rejected("23505", () -> jdbc.update("""
                    INSERT INTO payment.payment_events (provider_account_id, provider_event_id, event_type, body_sha256)
                    VALUES (?, 'evt_duplicate', 'payment.captured', ?)
                    """, order.account(), new byte[32]));
            }
            case "duplicate-refund" -> rejected("23505",
                () -> refund(order, capture, UUID.randomUUID(), UUID.randomUUID(), "rfnd_first", 500, "INR", 1500));
            case "duplicate-decision" -> rejected("23505",
                () -> refund(order, capture, UUID.randomUUID(), decision, "rfnd_other", 500, "INR", 1500));
            case "duplicate-operation" -> rejected("23505",
                () -> refund(order, capture, operation, UUID.randomUUID(), "rfnd_other", 500, "INR", 1500));
            case "wrong-account" -> {
                var wrong = new Order(order.id(), order.booking(), account());
                rejected("23503", () -> capture(wrong, "pay_wrong"));
                rejected("23503",
                    () -> refund(wrong, capture, UUID.randomUUID(), UUID.randomUUID(), null, 500, "INR", 1500));
            }
            case "wrong-currency" -> rejected("23503",
                () -> refund(order, capture, UUID.randomUUID(), UUID.randomUUID(), null, 500, "USD", 1500));
            case "non-captured" -> {
                UUID authorized = UUID.randomUUID();
                jdbc.update("""
                    INSERT INTO payment.payment_attempts
                        (id, order_id, provider_account_id, provider_payment_id, amount_paise, currency, status, observed_at)
                    VALUES (?, ?, ?, 'pay_unfunded', 1500, 'INR', 'AUTHORIZED', now())
                    """, authorized, order.id(), order.account());
                rejected("23503",
                    () -> refund(order, authorized, UUID.randomUUID(), UUID.randomUUID(), null, 500, "INR", 1500));
            }
            case "refund-exceeds-capture" -> rejected("23514",
                () -> refund(order, capture, UUID.randomUUID(), UUID.randomUUID(), null, 1501, "INR", 1500));
            case "missing-verification" -> rejected("23514", () -> jdbc.update("""
                INSERT INTO payment.payment_attempts
                    (id, order_id, provider_account_id, provider_payment_id, amount_paise, currency,
                     status, observed_at, captured_paise)
                VALUES (?, ?, ?, 'pay_unverified', 1500, 'INR', 'CAPTURED', now(), 1500)
                """, UUID.randomUUID(), order.id(), order.account()));
            case "bad-digest" -> rejected("23514", () -> event(order.account(), "evt_malformed", new byte[31]));
            default -> throw new AssertionError(scenario);
        }
    }

    private int concurrentEvent(UUID account, String eventId, CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
        return new TransactionTemplate(transactions).execute(status -> event(account, eventId, new byte[32]));
    }

    private int event(UUID account, String eventId, byte[] digest) {
        return jdbc.update("""
            INSERT INTO payment.payment_events (provider_account_id, provider_event_id, event_type, body_sha256)
            VALUES (?, ?, 'payment.captured', ?)
            ON CONFLICT (provider_account_id, provider_event_id) DO NOTHING
            """, account, eventId, digest);
    }

    private UUID account() {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO payment.provider_accounts (id, provider_code, merchant_reference) VALUES (?, 'RAZORPAY', ?)",
            id, "test-" + id);
        return id;
    }

    private Order order() {
        return insertOrder(booking(), account());
    }

    private Order insertOrder(UUID booking, UUID account) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO payment.payment_orders
                (id, booking_id, provider_account_id, order_operation_id, provider_order_id, amount_paise, status)
            VALUES (?, ?, ?, ?, 'order_shared', 1500, 'ORDER_READY')
            """, id, booking, account, UUID.randomUUID());
        return new Order(id, booking, account);
    }

    private UUID capture(Order order, String providerPaymentId) {
        var id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO payment.payment_attempts
                (id, order_id, provider_account_id, provider_payment_id, status,
                 amount_paise, currency, captured_paise, observed_at, verified_at)
            VALUES (?, ?, ?, ?, 'CAPTURED', 1500, 'INR', 1500, now(), now())
            """, id, order.id(), order.account(), providerPaymentId);
        return id;
    }

    private void refund(Order order, UUID capture, UUID operation, UUID decision, String providerRefundId,
                        int amountPaise, String currency, int capturedPaise) {
        jdbc.update("""
            INSERT INTO payment.refunds (id, payment_attempt_id, provider_account_id, operation_id, decision_id,
                provider_refund_id, reason_code, amount_paise, currency, captured_paise)
            VALUES (?, ?, ?, ?, ?, ?, 'BOOKING_CANCELLED', ?, ?, ?)
            """, UUID.randomUUID(), capture, order.account(), operation, decision, providerRefundId,
            amountPaise, currency, capturedPaise);
    }

    private UUID booking() {
        return booking(false, 10000);
    }

    private UUID booking(boolean expired, int refundBasisPoints) {
        return booking(expired, refundBasisPoints, UUID.randomUUID());
    }

    private UUID booking(boolean expired, int refundBasisPoints, UUID owner) {
        UUID venue = UUID.randomUUID();
        UUID court = UUID.randomUUID();
        UUID slot = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID claim = UUID.randomUUID();
        UUID sport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("""
                INSERT INTO identity.users (id, email_normalized, password_hash, status, created_at, updated_at)
                VALUES (?, ?, 'fixture-hash', 'ACTIVE', now(), now()) ON CONFLICT (id) DO NOTHING
                """, owner, owner + "@example.test");
            jdbc.update("""
                INSERT INTO catalog.venues (id, name, address_line_1, locality, region, postal_code, country_code,
                    location, time_zone, publication_state, approval_state, created_at, updated_at)
                VALUES (?, 'Payment Venue', '1 Court Road', 'Test', 'Test', '00000', 'IN',
                    public.ST_SetSRID(public.ST_MakePoint(72, 19), 4326)::public.geography,
                    'UTC', 'PUBLISHED', 'APPROVED', now(), now())
                """, venue);
            jdbc.update("""
                INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at)
                VALUES (?, ?, 'Payment Court', 'ACTIVE', now(), now())
                """, court, venue);
            jdbc.update("INSERT INTO catalog.court_sports (court_id, sport_id) VALUES (?, ?)", court, sport);
            jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
            jdbc.update("""
                INSERT INTO availability.slots (id, court_id, starts_at, ends_at)
                VALUES (?, ?, now() + interval '2 days', now() + interval '49 hours')
                """, slot, court);
            jdbc.update("""
                INSERT INTO booking.bookings (id, court_id, sport_id, customer_user_id, created_by,
                    quote_id, channel, status, starts_at, ends_at, total_paise, cancellation_policy_snapshot)
                SELECT ?, court_id, ?, ?, ?, ?, 'CUSTOMER', 'PENDING_PAYMENT', starts_at, ends_at, 1500,
                    jsonb_build_object('version', 1, 'refundBasisPoints', ?::integer) FROM availability.slots WHERE id = ?
                """, booking, sport, owner, owner, UUID.randomUUID(), refundBasisPoints, slot);
            jdbc.update("""
                INSERT INTO booking.booking_items (booking_id, court_id, item_no, slot_id, starts_at, ends_at, amount_paise)
                SELECT ?, court_id, 1, id, starts_at, ends_at, 1500 FROM availability.slots WHERE id = ?
                """, booking, slot);
            jdbc.update("""
                INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at, hold_expires_at, booking_id)
                SELECT ?, court_id, 'HELD', starts_at, ends_at, now() + CAST(? AS interval), ?
                FROM availability.slots WHERE id = ?
                """, claim, expired ? "-5 minutes" : "5 minutes", booking, slot);
            jdbc.update("""
                INSERT INTO booking.slot_holds (booking_id, claim_id, expires_at, created_at)
                VALUES (?, ?, now() + CAST(? AS interval), now() - interval '10 minutes')
                """, booking, claim, expired ? "-5 minutes" : "5 minutes");
        });
        return booking;
    }

    private static void rejected(String sqlState, Runnable write) {
        assertThatThrownBy(write::run).isInstanceOfSatisfying(DataIntegrityViolationException.class, error ->
            assertThat(error.getMostSpecificCause()).isInstanceOfSatisfying(SQLException.class,
                postgres -> assertThat(postgres.getSQLState()).isEqualTo(sqlState)));
    }

    private record Order(UUID id, UUID booking, UUID account) {}
}
