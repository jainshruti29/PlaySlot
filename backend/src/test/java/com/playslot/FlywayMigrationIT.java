package com.playslot;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;

import com.jayway.jsonpath.JsonPath;
import com.playslot.availability.application.port.in.GenerateSlots;
import com.playslot.availability.infrastructure.PostgresSlotGenerationLock;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.booking.application.port.in.ExpireBookingHolds;
import com.playslot.booking.application.port.in.FindActiveHold;
import com.playslot.booking.application.port.in.ReserveSlots;
import com.playslot.pricing.application.port.in.PricingRules;
import com.playslot.catalog.infrastructure.persistence.AmenityEntity;
import com.playslot.catalog.infrastructure.persistence.VenueAmenityEntity;
import com.playslot.catalog.infrastructure.persistence.VenueEntity;
import com.playslot.catalog.infrastructure.persistence.VenueMediaEntity;
import com.playslot.catalog.infrastructure.persistence.VenueSportEntity;
import com.playslot.search.application.port.in.NearbyVenues;
import com.playslot.venue.infrastructure.persistence.VenueMembershipEntity;
import com.playslot.identity.infrastructure.persistence.RefreshSessionEntity;
import com.playslot.identity.infrastructure.persistence.RefreshSessionRepository;
import com.playslot.identity.infrastructure.persistence.RefreshTokenEntity;
import com.playslot.identity.infrastructure.persistence.RefreshTokenRepository;
import com.playslot.identity.infrastructure.persistence.RoleEntity;
import com.playslot.identity.infrastructure.persistence.RoleRepository;
import com.playslot.identity.infrastructure.persistence.UserEntity;
import com.playslot.identity.infrastructure.persistence.UserRepository;
import com.playslot.identity.infrastructure.persistence.UserRoleEntity;
import com.playslot.identity.infrastructure.persistence.UserRoleId;
import com.playslot.identity.infrastructure.persistence.UserRoleRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.playslot.identity.application.port.in.ManageAccountProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "playslot.booking.hold-duration=PT10M",
    "playslot.mail.venue-decision-scheduling-enabled=false",
    "playslot.outbox.scheduling-enabled=false",
    "playslot.notification.scheduling-enabled=false",
    "playslot.booking.expiry.enabled=false"
})
@Import(FlywayMigrationIT.AuthorizationTestEndpoints.class)
class FlywayMigrationIT {

    @Autowired
    private io.micrometer.core.instrument.MeterRegistry metrics;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PricingRules pricing;

    @Autowired
    private GenerateSlots generator;

    @Autowired
    private NearbyVenues nearbyVenues;

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final String FIXTURE_HASH = "test-encoded-credential-fixture";

    @DynamicPropertySource
    static void configureCleanDatabase(DynamicPropertyRegistry properties) throws SQLException {
        TestSigningKey.configure(properties);
        String url = requiredEnvironmentVariable("PLAYSLOT_CI_DATABASE_URL");
        String user = requiredEnvironmentVariable("PLAYSLOT_CI_DATABASE_USER");
        String password = requiredEnvironmentVariable("PLAYSLOT_CI_DATABASE_PASSWORD");

        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             var result = statement.executeQuery("""
                 SELECT current_database() = 'playslot_ci'
                     AND NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname <> 'plpgsql')
                     AND NOT EXISTS (
                         SELECT 1 FROM pg_namespace
                         WHERE left(nspname, 3) <> 'pg_'
                           AND nspname NOT IN ('public', 'information_schema')
                     )
                     AND NOT EXISTS (
                         SELECT 1 FROM pg_class c
                         JOIN pg_namespace n ON n.oid = c.relnamespace
                         WHERE n.nspname = 'public'
                     )
                 """)) {
            if (!result.next() || !result.getBoolean(1)) {
                throw new IllegalStateException("Migration verification requires a disposable, empty playslot_ci database.");
            }
        }

        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired private EntityManager entityManager;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private UserRoleRepository grants;
    @Autowired private RefreshSessionRepository sessions;
    @Autowired private RefreshTokenRepository tokens;
    @Autowired private PasswordEncoder passwords;
    @Autowired private SecretKey signingKey;
    @Autowired private OwnershipFixtures ownership;
    @Autowired private ReserveSlots reservations;
    @Autowired private FindActiveHold activeHolds;
    @Autowired private ExpireBookingHolds holdExpiry;
    @Autowired private CourtInventoryGates courtGates;
    @LocalServerPort private int port;

    @Test
    void checksEndpointRolesAndMethodOwnershipUsingLiveGrants() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var customer = registerAndLogin(client);
            var owner = registerAndLogin(client);
            var admin = registerAndLogin(client);
            replacePlatformRole(owner.userId(), "PARTNER");
            replacePlatformRole(admin.userId(), "ADMIN");
            UUID booking = UUID.randomUUID();
            UUID venue = UUID.randomUUID();
            ownership.assign(booking, customer.userId());
            ownership.assign(venue, owner.userId());
            String payment = "/api/v1/bookings/" + booking + "/payment-orders";
            String courts = "/api/v1/courts/" + venue + "/maintenance-blocks";
            String administration = "/api/v1/admin/authorization-check";

            assertAuthFailure(call(client, "POST", payment, null), "INVALID_ACCESS_TOKEN");
            assertAuthFailure(call(client, "POST", courts, null), "INVALID_ACCESS_TOKEN");
            assertAuthFailure(call(client, "GET", administration, null), "INVALID_ACCESS_TOKEN");
            assertThat(call(client, "POST", payment, customer.access()).statusCode()).isEqualTo(200);
            assertThat(call(client, "POST", courts, owner.access()).statusCode()).isEqualTo(200);
            assertThat(call(client, "GET", administration, admin.access()).statusCode()).isEqualTo(200);

            assertForbidden(call(client, "POST", courts, customer.access()));
            assertForbidden(call(client, "GET", administration, owner.access()));
            assertForbidden(call(client, "POST", payment, admin.access()));
            ownership.assign(booking, owner.userId());
            ownership.assign(venue, admin.userId());
            assertForbidden(call(client, "POST", payment, customer.access()));
            assertForbidden(call(client, "POST", courts, owner.access()));
            ownership.assign(venue, owner.userId());
            jdbc.update("UPDATE identity.user_roles SET revoked_at = greatest(updated_at, now()), "
                + "updated_at = greatest(updated_at, now()) "
                + "WHERE user_id = ? AND role_code = 'PARTNER'", owner.userId());
            assertForbidden(call(client, "POST", courts, owner.access()));
        }
    }

    @Test
    void profileMethodRejectsASecondAccountsId() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            String own = "/api/v1/admin/profile-check/" + account.userId();
            String other = "/api/v1/admin/profile-check/" + UUID.randomUUID();
            replacePlatformRole(account.userId(), "ADMIN");
            assertThat(call(client, "GET", own, account.access()).statusCode()).isEqualTo(200);
            assertForbidden(call(client, "GET", other, account.access()));
        }
    }

    private void replacePlatformRole(UUID userId, String role) {
        jdbc.update("DELETE FROM identity.user_roles WHERE user_id = ?", userId);
        jdbc.update("INSERT INTO identity.user_roles (user_id, role_code, created_at, updated_at) "
            + "VALUES (?, ?, now(), now())", userId, role);
    }

    private HttpResponse<String> call(HttpClient client, String method, String path, String token) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).method(method, HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertForbidden(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(403);
        String code = JsonPath.read(response.body(), "$.code");
        assertThat(code).isEqualTo("FORBIDDEN");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AuthorizationTestEndpoints {
        @Bean OwnershipFixtures ownershipFixtures() { return new OwnershipFixtures(); }

        @Bean RoleProtectedEndpoints roleProtectedEndpoints(ManageAccountProfile profiles) {
            return new RoleProtectedEndpoints(profiles);
        }
    }

    static class OwnershipFixtures {
        private final Map<UUID, UUID> owners = new ConcurrentHashMap<>();

        void assign(UUID resourceId, UUID accountId) { owners.put(resourceId, accountId); }

        public UUID owner(UUID resourceId) { return owners.get(resourceId); }
    }

    @TestComponent
    @RestController
    static class RoleProtectedEndpoints {
        private final ManageAccountProfile profiles;

        RoleProtectedEndpoints(ManageAccountProfile profiles) { this.profiles = profiles; }

        @PostMapping("/api/v1/bookings/{id}/payment-orders")
        @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, @ownershipFixtures.owner(#id))")
        public void payment(@PathVariable UUID id) {}

        @PostMapping("/api/v1/courts/{id}/maintenance-blocks")
        @PreAuthorize("@resourceAccess.isVenueOwner(authentication, @ownershipFixtures.owner(#id))")
        public void courts(@PathVariable UUID id) {}

        @GetMapping("/api/v1/admin/authorization-check")
        @PreAuthorize("@resourceAccess.isAdministrator(authentication)")
        public void admin() {}

        @GetMapping("/api/v1/admin/profile-check/{id}")
        public ManageAccountProfile.View profile(@PathVariable UUID id) { return profiles.read(id); }
    }

    @Test
    void logsInAndReturnsOwnProfileWithCurrentRoleGrants() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            assertThat(pair.response().headers().firstValue("Cache-Control")).contains("no-store");
            int expiresIn = JsonPath.read(pair.response().body(), "$.expiresIn");
            String tokenType = JsonPath.read(pair.response().body(), "$.tokenType");
            assertThat(expiresIn).isEqualTo(600);
            assertThat(tokenType).isEqualTo("Bearer");
            var profile = me(client, pair.access());
            assertThat(profile.statusCode()).isEqualTo(200);
            String userId = JsonPath.read(profile.body(), "$.accountId");
            assertThat(userId).isEqualTo(pair.userId().toString());
            List<String> roles = JsonPath.read(profile.body(), "$.platformRoles");
            assertThat(roles).containsExactly("CUSTOMER");
            jdbc.update("""
                UPDATE identity.user_roles
                SET revoked_at = greatest(updated_at, now()), updated_at = greatest(updated_at, now())
                WHERE user_id = ?
                """,
                pair.userId());
            var afterRevocation = me(client, pair.access());
            assertThat(afterRevocation.statusCode()).isEqualTo(200);
            List<String> currentRoles = JsonPath.read(afterRevocation.body(), "$.platformRoles");
            assertThat(currentRoles).isEmpty();
        }
    }

    @Test
    void rejectsWrongPasswordsUnknownAccountsAndDisabledAccountsUniformly() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            assertAuthFailure(login(client, pair.email(), "incorrect password"), "INVALID_CREDENTIALS");
            assertAuthFailure(login(client, "unknown@example.test", LOGIN_PASSWORD), "INVALID_CREDENTIALS");
            jdbc.update("UPDATE identity.users SET status = 'DISABLED', updated_at = now() WHERE id = ?", pair.userId());
            assertAuthFailure(login(client, pair.email(), LOGIN_PASSWORD), "INVALID_CREDENTIALS");
            assertAuthFailure(me(client, pair.access()), "INVALID_ACCESS_TOKEN");
            assertAuthFailure(refresh(client, pair.refresh()), "INVALID_CREDENTIALS");
            assertThat(sessions.findByUserId(pair.userId())).hasSize(1);
        }
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private Clock clock;

    @Test
    void limitsPasswordEntryByNormalizedEmailAndResetsTheWindow() throws Exception {
        org.mockito.Mockito.doReturn(Instant.now()).when(clock).instant();
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            for (int attempt = 0; attempt < 11; attempt++) {
                assertAuthFailure(login(client, pair.email(), "incorrect password"), "INVALID_CREDENTIALS");
            }
            var blocked = login(client, " " + pair.email().toUpperCase(java.util.Locale.ROOT) + " ", LOGIN_PASSWORD);
            assertThat(blocked.statusCode()).isEqualTo(429);
            assertThat((String) JsonPath.read(blocked.body(), "$.code")).isEqualTo("AUTH_REQUEST_LIMIT");
            assertThat(sessions.findByUserId(pair.userId())).hasSize(1);
            assertThat(registerAndLogin(client).access()).isNotBlank();

            byte[] bucket = MessageDigest.getInstance("SHA-256").digest(
                ("login:email:" + pair.email()).getBytes(StandardCharsets.UTF_8));
            jdbc.update("UPDATE identity.challenge_limits SET window_started = now() - interval '30 minutes' WHERE bucket = ?",
                bucket);
            assertThat(login(client, pair.email(), LOGIN_PASSWORD).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void limitsDuplicateRegistrationByNormalizedEmail() throws Exception {
        org.mockito.Mockito.doReturn(Instant.now()).when(clock).instant();
        try (var client = HttpClient.newHttpClient()) {
            String email = UUID.randomUUID() + "@example.test";
            String registration = """
                {"email":"%s","password":"%s"}
                """.formatted(email, LOGIN_PASSWORD);
            for (int attempt = 0; attempt < 6; attempt++) {
                assertThat(client.send(jsonRequest("/api/v1/auth/register", registration),
                    HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(202);
            }
            var rejected = client.send(jsonRequest("/api/v1/auth/register", """
                {"email":"%s","password":"%s"}
                """.formatted(email.toUpperCase(java.util.Locale.ROOT), LOGIN_PASSWORD)),
                HttpResponse.BodyHandlers.ofString());
            assertThat(rejected.statusCode()).isEqualTo(429);
            assertThat((String) JsonPath.read(rejected.body(), "$.code")).isEqualTo("AUTH_REQUEST_LIMIT");

        }
    }

    @Test
    void rejectsMissingBearerAndBadSignatureAndClaims() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            UUID sessionId = sessions.findByUserId(pair.userId()).getFirst().id();
            Instant now = Instant.now();
            assertAuthFailure(me(client, null), "INVALID_ACCESS_TOKEN");
            assertAuthFailure(me(client, pair.refresh()), "INVALID_ACCESS_TOKEN");
            byte[] otherKey = new byte[32];
            new SecureRandom().nextBytes(otherKey);
            assertAuthFailure(me(client, signed(new SecretKeySpec(otherKey, "HmacSHA256"),
                pair.userId(), sessionId, now, claims -> {})), "INVALID_ACCESS_TOKEN");
            for (Consumer<JwtClaimsSet.Builder> change : List.<Consumer<JwtClaimsSet.Builder>>of(
                claims -> claims.issuer("https://other.example.test"),
                claims -> claims.audience(List.of("another-service")),
                claims -> claims.issuedAt(now.minusSeconds(601)).expiresAt(now.minusSeconds(1)),
                claims -> claims.notBefore(now.plusSeconds(60)),
                claims -> claims.subject("not-a-uuid"),
                claims -> claims.claim("sid", UUID.randomUUID().toString()),
                claims -> claims.claims(values -> values.remove("jti")),
                claims -> claims.claims(values -> values.remove("exp")),
                claims -> claims.claim("token_use", "refresh")
            )) {
                assertAuthFailure(me(client, signed(signingKey, pair.userId(), sessionId, now, change)),
                    "INVALID_ACCESS_TOKEN");
            }
        }
    }

    @Test
    void malformedCredentialsFailClosedAndTokenRolesCannotElevatePrivileges() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            var other = registerAndLogin(client);
            UUID sessionId = sessions.findByUserId(account.userId()).getFirst().id();
            for (String malformed : List.of("malformed", "a.b.c", "e30.e30.invalid")) {
                assertAuthFailure(me(client, malformed), "INVALID_ACCESS_TOKEN");
                assertAuthFailure(refresh(client, malformed), "INVALID_CREDENTIALS");
            }
            String roleClaim = signed(signingKey, account.userId(), sessionId, Instant.now(),
                claims -> claims.claim("roles", List.of("ADMIN", "PARTNER")));
            var profile = me(client, roleClaim);
            assertThat(profile.statusCode()).isEqualTo(200);
            List<String> roles = JsonPath.read(profile.body(), "$.platformRoles");
            assertThat(roles).containsExactly("CUSTOMER");
            assertForbidden(call(client, "GET", "/api/v1/admin/authorization-check", roleClaim));
            String mismatchedSubject = signed(signingKey, other.userId(), sessionId, Instant.now(), claims -> {});
            assertAuthFailure(me(client, mismatchedSubject), "INVALID_ACCESS_TOKEN");
        }
    }

    @Test
    void passwordResetRequestDoesNotDiscloseWhetherAnAccountExists() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            var known = requestChallenge(client, "password-reset", account.email());
            var unknown = requestChallenge(client, "password-reset", UUID.randomUUID() + "@example.test");
            assertThat(known.statusCode()).isEqualTo(202);
            assertThat(unknown.statusCode()).isEqualTo(known.statusCode());
            assertThat(unknown.body()).isEqualTo(known.body()).isEmpty();
            assertThat(known.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(unknown.headers().firstValue("Cache-Control")).isEqualTo(known.headers().firstValue("Cache-Control"));
        }
    }

    @Test
    void rotatesRefreshTokenAndCommitsRevocationOnReplay() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var first = registerAndLogin(client);
            var rotated = refresh(client, first.refresh());
            assertThat(rotated.statusCode()).isEqualTo(200);
            String nextRefresh = JsonPath.read(rotated.body(), "$.refreshToken");
            String nextAccess = JsonPath.read(rotated.body(), "$.accessToken");
            assertThat(nextRefresh).hasSize(43).isNotEqualTo(first.refresh());
            assertThat(me(client, nextAccess).statusCode()).isEqualTo(200);
            var digest = MessageDigest.getInstance("SHA-256");
            var original = tokens.findByCredentialDigest(digest.digest(first.refresh()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8))).orElseThrow();
            var successor = tokens.findByCredentialDigest(digest.digest(nextRefresh
                .getBytes(java.nio.charset.StandardCharsets.UTF_8))).orElseThrow();
            assertThat(original.consumedAt()).isNotNull();
            assertThat(successor.predecessorId()).isEqualTo(original.id());
            assertAuthFailure(refresh(client, first.refresh()), "INVALID_CREDENTIALS");
            assertAuthFailure(refresh(client, nextRefresh), "INVALID_CREDENTIALS");
            assertAuthFailure(me(client, nextAccess), "INVALID_ACCESS_TOKEN");
            assertThat(jdbc.queryForObject("SELECT revocation_reason FROM identity.refresh_sessions WHERE id = ?",
                String.class, successor.sessionId())).isEqualTo("REPLAY");
        }
    }

    @Test
    void concurrentRefreshGrantsOneSuccessorAndRevokesTheFamily() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var first = registerAndLogin(client);
            var request = refreshRequest(first.refresh());
            var left = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            var right = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            var results = List.of(left.get(), right.get());
            assertThat(results).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 401);
            var success = results.stream().filter(result -> result.statusCode() == 200).findFirst().orElseThrow();
            assertAuthFailure(me(client, JsonPath.read(success.body(), "$.accessToken")), "INVALID_ACCESS_TOKEN");
        }
    }

    @Test
    void logoutIsIdempotentAndLeavesOtherDevicesActive() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var first = registerAndLogin(client);
            var other = login(client, first.email(), LOGIN_PASSWORD);
            assertThat(other.statusCode()).isEqualTo(200);
            var logout = jsonRequest("/api/v1/auth/logout", """
                {"refreshToken":"%s"}
                """.formatted(first.refresh()));
            assertThat(client.send(logout, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(204);
            assertThat(client.send(logout, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(204);
            assertAuthFailure(me(client, first.access()), "INVALID_ACCESS_TOKEN");
            assertThat(me(client, JsonPath.read(other.body(), "$.accessToken")).statusCode()).isEqualTo(200);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsRefreshAndBearerForExpiredSession(boolean absoluteExpiryReached) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            UUID sessionId = sessions.findByUserId(pair.userId()).getFirst().id();
            Instant now = Instant.now();
            var expired = now.minusSeconds(60).atOffset(java.time.ZoneOffset.UTC);
            var absoluteExpiry = absoluteExpiryReached ? expired : now.plusSeconds(3600).atOffset(java.time.ZoneOffset.UTC);
            jdbc.update("""
                UPDATE identity.refresh_sessions SET issued_at = now() - interval '30 days',
                    idle_expires_at = ?, absolute_expires_at = ? WHERE id = ?
                """, expired, absoluteExpiry, sessionId);
            assertAuthFailure(refresh(client, pair.refresh()), "INVALID_CREDENTIALS");
            assertAuthFailure(me(client, pair.access()), "INVALID_ACCESS_TOKEN");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.refresh_tokens WHERE session_id = ?",
                Integer.class, sessionId)).isEqualTo(1);
        }
    }

    @Test
    void rejectsExpiredRefreshTokenAndCapsNewIdleDeadlineAtAbsoluteExpiry() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            var family = sessions.findByUserId(pair.userId()).getFirst();
            jdbc.update("""
                UPDATE identity.refresh_sessions SET idle_expires_at = now() + interval '1 hour',
                    absolute_expires_at = now() + interval '1 hour' WHERE id = ?
                """, family.id());
            var rotated = refresh(client, pair.refresh());
            assertThat(rotated.statusCode()).isEqualTo(200);
            var capped = sessions.findById(family.id()).orElseThrow();
            assertThat(capped.idleExpiresAt()).isEqualTo(capped.absoluteExpiresAt());

            jdbc.update("""
                UPDATE identity.refresh_tokens SET issued_at = now() - interval '2 hours',
                    expires_at = now() - interval '1 hour' WHERE session_id = ? AND consumed_at IS NULL
                """, family.id());
            assertAuthFailure(refresh(client, JsonPath.read(rotated.body(), "$.refreshToken")), "INVALID_CREDENTIALS");
            assertThat(me(client, JsonPath.read(rotated.body(), "$.accessToken")).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void logoutWithConsumedTokenRevokesSuccessorAndUnknownTokenIsNoOp() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            var rotated = refresh(client, pair.refresh());
            assertThat(rotated.statusCode()).isEqualTo(200);
            String successor = JsonPath.read(rotated.body(), "$.refreshToken");
            String access = JsonPath.read(rotated.body(), "$.accessToken");
            assertThat(logout(client, "unrecognized-token").statusCode()).isEqualTo(204);
            assertThat(me(client, access).statusCode()).isEqualTo(200);
            assertThat(logout(client, pair.refresh()).statusCode()).isEqualTo(204);
            assertAuthFailure(refresh(client, successor), "INVALID_CREDENTIALS");
            assertAuthFailure(me(client, access), "INVALID_ACCESS_TOKEN");
            UUID sessionId = sessions.findByUserId(pair.userId()).getFirst().id();
            assertThat(jdbc.queryForObject("SELECT revocation_reason FROM identity.refresh_sessions WHERE id = ?",
                String.class, sessionId)).isEqualTo("LOGOUT");
        }
    }

    @Test
    void browserCredentialsRequireBearerHeaderOrJsonAndCrossOriginPreflightReceivesNoGrant() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var pair = registerAndLogin(client);
            assertThat(pair.response().headers().firstValue("Set-Cookie")).isEmpty();
            var cookieOnly = HttpRequest.newBuilder(uri("/api/v1/me"))
                .header("Cookie", "access_token=" + pair.access() + "; refreshToken=" + pair.refresh())
                .GET().build();
            assertAuthFailure(client.send(cookieOnly, HttpResponse.BodyHandlers.ofString()), "INVALID_ACCESS_TOKEN");
            var queryOnly = HttpRequest.newBuilder(uri("/api/v1/me?access_token=" + pair.access())).GET().build();
            assertAuthFailure(client.send(queryOnly, HttpResponse.BodyHandlers.ofString()), "INVALID_ACCESS_TOKEN");
            var formLogout = HttpRequest.newBuilder(uri("/api/v1/auth/logout"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("refreshToken=" + pair.refresh())).build();
            assertThat(client.send(formLogout, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(415);

            var preflight = HttpRequest.newBuilder(uri("/api/v1/auth/refresh"))
                .header("Origin", "https://untrusted.example.test")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
            var preflightResponse = client.send(preflight, HttpResponse.BodyHandlers.ofString());
            assertThat(preflightResponse.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
            var rotated = refresh(client, pair.refresh());
            assertThat(rotated.statusCode()).isEqualTo(200);
            assertThat(rotated.headers().firstValue("Set-Cookie")).isEmpty();
        }
    }

    private HttpResponse<String> logout(HttpClient client, String token) throws Exception {
        return client.send(jsonRequest("/api/v1/auth/logout", """
            {"refreshToken":"%s"}
            """.formatted(token)), HttpResponse.BodyHandlers.ofString());
    }

    private static final String LOGIN_PASSWORD = "test-only login password";

    private SignInFixture registerAndLogin(HttpClient client) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        var registered = client.send(registrationRequest("""
            {"email":"%s","password":"%s"}
            """.formatted(email, LOGIN_PASSWORD)), HttpResponse.BodyHandlers.ofString());
        assertThat(registered.statusCode()).isEqualTo(202);
        var login = login(client, " " + email.toUpperCase(java.util.Locale.ROOT) + " ", LOGIN_PASSWORD);
        assertThat(login.statusCode()).isEqualTo(200);
        return new SignInFixture(email, users.findByEmail(email).orElseThrow().id(), login);
    }

    private HttpResponse<String> login(HttpClient client, String email, String password) throws Exception {
        return client.send(jsonRequest("/api/v1/auth/login", """
            {"email":"%s","password":"%s"}
            """.formatted(email, password)), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> refresh(HttpClient client, String token) throws Exception {
        return client.send(refreshRequest(token), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest refreshRequest(String token) {
        return jsonRequest("/api/v1/auth/refresh", """
            {"refreshToken":"%s"}
            """.formatted(token));
    }

    private HttpResponse<String> me(HttpClient client, String token) throws Exception {
        var request = HttpRequest.newBuilder(uri("/api/v1/me"))
            .timeout(java.time.Duration.ofSeconds(15));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertAuthFailure(HttpResponse<String> response, String expectedCode) {
        assertThat(response.statusCode()).isEqualTo(401);
        String code = JsonPath.read(response.body(), "$.code");
        assertThat(code).isEqualTo(expectedCode);
    }

    private static String signed(SecretKey key, UUID userId, UUID sessionId, Instant now,
                                 Consumer<JwtClaimsSet.Builder> customization) {
        var claims = JwtClaimsSet.builder().issuer("https://playslot.local").audience(List.of("playslot-api"))
            .subject(userId.toString()).id(UUID.randomUUID().toString()).claim("sid", sessionId.toString())
            .claim("token_use", "playslot-access").issuedAt(now).expiresAt(now.plusSeconds(60));
        customization.accept(claims);
        var encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
            .getTokenValue();
    }

    private record SignInFixture(String email, UUID userId, HttpResponse<String> response) {
        String access() { return JsonPath.read(response.body(), "$.accessToken"); }
        String refresh() { return JsonPath.read(response.body(), "$.refreshToken"); }
    }

    @Test
    void concurrentRegistrationCreatesOneCustomerAndReturnsSafeResponses() throws Exception {
        String email = "concurrent@example.test";
        String password = "test-only long password";
        try (HttpClient client = HttpClient.newHttpClient()) {
            var first = client.sendAsync(registrationRequest("""
                {"email":" Concurrent@Example.Test ","password":"%s","role":"ADMIN"}
                """.formatted(password)), HttpResponse.BodyHandlers.ofString());
            var second = client.sendAsync(registrationRequest("""
                {"email":"%s","password":"%s"}
                """.formatted(email, password)), HttpResponse.BodyHandlers.ofString());
            var results = java.util.List.of(first.get(), second.get());
            assertThat(results).extracting(HttpResponse::statusCode).containsExactly(202, 202);
            for (var response : results) {
                assertThat(response.body()).isEmpty();
                assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            }
            var duplicate = client.send(registrationRequest("""
                {"email":"%s","password":"different test fixture password","role":"ADMIN"}
                """.formatted(email)), HttpResponse.BodyHandlers.ofString());
            assertThat(duplicate.statusCode()).isEqualTo(202);
            assertThat(duplicate.body()).isEmpty();
        }
        var account = users.findByEmail(email).orElseThrow();
        assertThat(account.status()).isEqualTo(UserEntity.Status.ACTIVE);
        assertThat(account.passwordHash()).startsWith("{pbkdf2-sha256-v1}").doesNotContain(password);
        assertThat(passwords.matches(password, account.passwordHash())).isTrue();
        assertThat(passwords.matches("different password", account.passwordHash())).isFalse();
        assertThat(passwords.encode(password)).isNotEqualTo(account.passwordHash());
        assertThat(grants.findByIdUserIdAndRevokedAtIsNull(account.id()))
            .extracting(grant -> grant.id().roleCode()).containsExactly(RoleEntity.Code.CUSTOMER);
    }

    @Test
    void rejectsInvalidRegistrationWithoutPersistingAnAccount() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String payload : java.util.List.of(
                "{\"email\":\"invalid-email\",\"password\":\"test-only long password\"}",
                "{\"email\":\"invalid@example.test\",\"password\":\"short\"}",
                "{\"email\":\"invalid@example.test\"}",
                "{\"email\":\"invalid@example.test\",\"password\":\"" + "a".repeat(129) + "\"}"
            )) {
                var response = client.send(registrationRequest(payload), HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(400);
                assertThat(response.body()).contains("VALIDATION_ERROR")
                    .doesNotContain("test-only long password", "invalid@example.test", "short");
            }
        }
        assertThat(users.findByEmail("invalid@example.test")).isEmpty();
    }

    private HttpRequest registrationRequest(String json) {
        return jsonRequest("/api/v1/auth/register", json);
    }

    private HttpRequest jsonRequest(String path, String json) {
        return HttpRequest.newBuilder(uri(path))
            .timeout(java.time.Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    @Test
    void updatesOnlyOwnProfileAndRejectsProtectedOrInvalidFields() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            var other = registerAndLogin(client);
            assertAuthFailure(profileWrite(client, "PATCH", "/api/v1/me", null,
                "{\"displayName\":\"Anonymous\"}"), "INVALID_ACCESS_TOKEN");
            for (String extra : List.of("\"platformRoles\":[\"ADMIN\"]", "\"status\":\"DISABLED\"",
                "\"emailVerified\":true", "\"email\":\"changed@example.test\"", "\"accountId\":\"" + other.userId() + "\"")) {
                assertThat(profileWrite(client, "PATCH", "/api/v1/me", account.access(),
                    "{\"displayName\":\"Forbidden\"," + extra + "}").statusCode()).isEqualTo(400);
            }
            assertThat(profileWrite(client, "PATCH", "/api/v1/me", account.access(),
                "{\"displayName\":\"   \"}").statusCode()).isEqualTo(400);
            assertThat(profileWrite(client, "PATCH", "/api/v1/me", account.access(),
                "{\"displayName\":\"  Court Player  \"}").statusCode()).isEqualTo(204);
            var profile = me(client, account.access());
            String displayName = JsonPath.read(profile.body(), "$.displayName");
            String email = JsonPath.read(profile.body(), "$.email");
            boolean verified = JsonPath.read(profile.body(), "$.emailVerified");
            List<String> profileRoles = JsonPath.read(profile.body(), "$.platformRoles");
            assertThat(displayName).isEqualTo("Court Player");
            assertThat(email).isEqualTo(account.email());
            assertThat(verified).isFalse();
            assertThat(profileRoles).containsExactly("CUSTOMER");
            assertThat(me(client, other.access()).body()).doesNotContain("Court Player");
        }
    }

    @Test
    void changesPasswordWithCurrentCredentialAndInvalidatesOutstandingResetAndSessions() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            assertThat(requestChallenge(client, "password-reset", account.email()).statusCode()).isEqualTo(202);
            String code = mailpitCode(client, account.email());
            String next = "replacement test password";
            String body = "{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(LOGIN_PASSWORD, next);
            assertAuthFailure(profileWrite(client, "POST", "/api/v1/me/password", null, body), "INVALID_ACCESS_TOKEN");
            assertThat(profileWrite(client, "POST", "/api/v1/me/password", account.access(),
                body.replace(LOGIN_PASSWORD, "wrong password")).statusCode()).isEqualTo(400);
            assertThat(profileWrite(client, "POST", "/api/v1/me/password", account.access(),
                body.replace(next, "short")).statusCode()).isEqualTo(400);
            assertThat(me(client, account.access()).statusCode()).isEqualTo(200);
            assertThat(profileWrite(client, "POST", "/api/v1/me/password", account.access(), body).statusCode()).isEqualTo(204);
            assertAuthFailure(me(client, account.access()), "INVALID_ACCESS_TOKEN");
            assertAuthFailure(refresh(client, account.refresh()), "INVALID_CREDENTIALS");
            assertAuthFailure(login(client, account.email(), LOGIN_PASSWORD), "INVALID_CREDENTIALS");
            assertThat(login(client, account.email(), next).statusCode()).isEqualTo(200);
            assertThat(client.send(challengeConfirmation("password-reset", code, "new test-only password"),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        }
    }

    private HttpResponse<String> profileWrite(HttpClient client, String method, String path, String token, String body)
        throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void verifiesEmailUsingMailpitAndRejectsReuse() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            assertThat(requestChallenge(client, "email-verification", account.email()).statusCode()).isEqualTo(202);
            String code = mailpitCode(client, account.email());
            var confirm = challengeConfirmation("email-verification", code, null);
            assertThat(client.send(confirm, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(204);
            assertThat(client.send(confirm, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
            assertThat(jdbc.queryForObject("SELECT email_verified_at IS NOT NULL FROM identity.users WHERE id = ?",
                Boolean.class, account.userId())).isTrue();
            var known = requestChallenge(client, "email-verification", account.email());
            var unknown = requestChallenge(client, "email-verification", UUID.randomUUID() + "@example.test");
            assertThat(unknown.statusCode()).isEqualTo(known.statusCode()).isEqualTo(202);
            assertThat(unknown.body()).isEqualTo(known.body()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void resetsPasswordOnceAndRevokesEverySession(boolean clockMovesBackwards) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            var second = login(client, account.email(), LOGIN_PASSWORD);
            assertThat(second.statusCode()).isEqualTo(200);
            Instant issuedAt = Instant.now();
            if (clockMovesBackwards) org.mockito.Mockito.doReturn(issuedAt).when(clock).instant();
            assertThat(requestChallenge(client, "password-reset", account.email()).statusCode()).isEqualTo(202);
            String code = mailpitCode(client, account.email());
            var wrongPurpose = challengeConfirmation("email-verification", code, null);
            assertThat(client.send(wrongPurpose, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
            if (clockMovesBackwards) org.mockito.Mockito.doReturn(issuedAt.minusSeconds(1)).when(clock).instant();
            String password = "different test password";
            var request = challengeConfirmation("password-reset", code, password);
            var left = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            var right = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            assertThat(List.of(left.get().statusCode(), right.get().statusCode())).containsExactlyInAnyOrder(204, 400);
            if (clockMovesBackwards) org.mockito.Mockito.doCallRealMethod().when(clock).instant();
            assertAuthFailure(me(client, account.access()), "INVALID_ACCESS_TOKEN");
            assertAuthFailure(me(client, JsonPath.read(second.body(), "$.accessToken")), "INVALID_ACCESS_TOKEN");
            assertAuthFailure(refresh(client, account.refresh()), "INVALID_CREDENTIALS");
            assertAuthFailure(login(client, account.email(), LOGIN_PASSWORD), "INVALID_CREDENTIALS");
            assertThat(login(client, account.email(), password).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void rejectsExpiredCodeAndCapsRequestsWithoutChangingPublicResponse() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var account = registerAndLogin(client);
            assertThat(requestChallenge(client, "password-reset", account.email()).statusCode()).isEqualTo(202);
            String code = mailpitCode(client, account.email());
            jdbc.update("""
                UPDATE identity.account_challenges SET issued_at = now() - interval '16 minutes',
                    expires_at = now() - interval '1 minute' WHERE user_id = ?
                """, account.userId());
            var expired = challengeConfirmation("password-reset", code, "unused test password");
            assertThat(client.send(expired, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
            for (int attempt = 0; attempt < 4; attempt++) {
                assertThat(requestChallenge(client, "password-reset", account.email()).statusCode()).isEqualTo(202);
            }
            byte[] bucket = MessageDigest.getInstance("SHA-256").digest(
                ("RESET_PASSWORD:email:" + account.email()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThat(jdbc.queryForObject("SELECT attempts FROM identity.challenge_limits WHERE bucket = ?",
                Integer.class, bucket)).isBetween(1, 3);
            assertThat(login(client, account.email(), LOGIN_PASSWORD).statusCode()).isEqualTo(200);
        }
    }

    private HttpResponse<String> requestChallenge(HttpClient client, String flow, String email) throws Exception {
        return client.send(jsonRequest("/api/v1/auth/" + flow + "/request",
            "{\"email\":\"%s\"}".formatted(email)), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest challengeConfirmation(String flow, String code, String password) {
        String body = password == null ? "{\"token\":\"%s\"}".formatted(code)
            : "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(code, password);
        return jsonRequest("/api/v1/auth/" + flow + "/confirm", body);
    }

    private String mailpitCode(HttpClient client, String email) throws Exception {
        String query = java.net.URLEncoder.encode("to:" + email, java.nio.charset.StandardCharsets.UTF_8);
        URI url = URI.create(requiredEnvironmentVariable("PLAYSLOT_CI_MAILPIT_URL") + "/view/latest.txt?query=" + query);
        var request = HttpRequest.newBuilder(url).timeout(java.time.Duration.ofSeconds(3)).GET().build();
        for (int attempt = 0; attempt < 40; attempt++) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                var match = java.util.regex.Pattern.compile("PlaySlot code: ([A-Za-z0-9_-]{43})").matcher(response.body());
                if (match.find()) {
                    return match.group(1);
                }
            }
            Thread.sleep(250);
        }
        throw new AssertionError("The expected code was not delivered to Mailpit");
    }

    @Test
    void administratorsManageSportsAndCanRestoreDisabledEntries() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var customer = registerAndLogin(client);
            var administrator = registerAndLogin(client);
            replacePlatformRole(administrator.userId(), "ADMIN");
            String path = "/api/v1/admin/sports";
            String bearer = administrator.access();
            String body = "{\"code\":\"table-tennis\",\"name\":\" Table Tennis \"}";
            assertAuthFailure(call(client, "GET", path, null), "INVALID_ACCESS_TOKEN");
            assertForbidden(call(client, "GET", path, customer.access()));
            assertForbidden(profileWrite(client, "POST", path, customer.access(), body));

            var seedList = call(client, "GET", path, bearer);
            assertThat(seedList.statusCode()).isEqualTo(200);
            List<String> codes = JsonPath.read(seedList.body(), "$[*].code");
            assertThat(codes).containsExactly("badminton", "basketball", "cricket", "football", "pickleball", "tennis");
            var created = profileWrite(client, "POST", path, bearer, body);
            assertThat(created.statusCode()).isEqualTo(201);
            String id = JsonPath.read(created.body(), "$.id");
            String name = JsonPath.read(created.body(), "$.name");
            assertThat(name).isEqualTo("Table Tennis");
            String resource = path + "/" + id;
            assertThat(created.headers().firstValue("Location")).contains(resource);
            assertThat(call(client, "GET", resource, bearer).statusCode()).isEqualTo(200);
            var duplicate = profileWrite(client, "POST", path, bearer, body);
            assertThat(duplicate.statusCode()).isEqualTo(409);
            String reason = JsonPath.read(duplicate.body(), "$.code");
            assertThat(reason).isEqualTo("SPORT_CODE_EXISTS");
            assertThat(profileWrite(client, "POST", path, bearer,
                "{\"code\":\"Invalid Code\",\"name\":\"Test\"}").statusCode()).isEqualTo(400);
            assertThat(profileWrite(client, "PATCH", resource, bearer,
                "{\"code\":\"different\",\"name\":\"Test\"}").statusCode()).isEqualTo(400);
            assertThat(profileWrite(client, "PATCH", resource, bearer, "{}").statusCode()).isEqualTo(400);
            assertThat(profileWrite(client, "PATCH", resource, bearer,
                "{\"name\":\"  \"}").statusCode()).isEqualTo(400);
            assertThat(profileWrite(client, "PATCH", resource, bearer,
                "{\"name\":\"Indoor Table Tennis\"}").statusCode()).isEqualTo(200);
            assertThat(call(client, "DELETE", resource, bearer).statusCode()).isEqualTo(204);
            assertThat(call(client, "DELETE", resource, bearer).statusCode()).isEqualTo(204);
            var disabled = call(client, "GET", resource, bearer);
            boolean enabled = JsonPath.read(disabled.body(), "$.enabled");
            String changedName = JsonPath.read(disabled.body(), "$.name");
            assertThat(enabled).isFalse();
            assertThat(changedName).isEqualTo("Indoor Table Tennis");
            var restored = profileWrite(client, "PATCH", resource, bearer, "{\"enabled\":true}");
            assertThat(restored.statusCode()).isEqualTo(200);
            boolean restoredEnabled = JsonPath.read(restored.body(), "$.enabled");
            assertThat(restoredEnabled).isTrue();
            assertThat(call(client, "GET", path + "/" + UUID.randomUUID(), bearer).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void ownerApplicationAndVenueApprovalAreAuditedAndRequireIndependentReviewer() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var owner = registerAndLogin(client);
            var reviewer = registerAndLogin(client);
            var unrelated = registerAndLogin(client);
            String onboarding = "/api/v1/partner/onboarding";
            String decision = "/api/v1/admin/owner-applications/" + owner.userId() + "/decisions";
            String approveOwner = "{\"action\":\"APPROVE\",\"reasonCode\":\"IDENTITY_CHECKED\"}";
            assertAuthFailure(call(client, "POST", onboarding, null), "INVALID_ACCESS_TOKEN");
            assertThat(call(client, "POST", onboarding, owner.access()).statusCode()).isEqualTo(202);
            assertThat(call(client, "POST", onboarding, owner.access()).statusCode()).isEqualTo(202);
            assertForbidden(profileWrite(client, "POST", decision, owner.access(), approveOwner));

            // Even a designated administrator may not review their own application or venue.
            grantOnboardingReviewer(owner.userId());
            assertForbidden(profileWrite(client, "POST", decision, owner.access(), approveOwner));
            replacePlatformRole(reviewer.userId(), "ADMIN");
            assertForbidden(profileWrite(client, "POST", decision, reviewer.access(), approveOwner));
            jdbc.update("INSERT INTO venue.onboarding_reviewers (user_id) VALUES (?)", reviewer.userId());
            var approved = profileWrite(client, "POST", decision, reviewer.access(), approveOwner);
            assertThat(approved.statusCode()).isEqualTo(200);
            String status = JsonPath.read(approved.body(), "$.status");
            assertThat(status).isEqualTo("APPROVED");
            assertThat(profileWrite(client, "POST", decision, reviewer.access(), approveOwner).statusCode()).isEqualTo(409);
            assertThat(jdbc.queryForList("SELECT role_code FROM identity.user_roles WHERE user_id = ? ORDER BY role_code",
                String.class, owner.userId())).containsExactly("ADMIN", "CUSTOMER", "PARTNER");

            String draft = """
                {"name":"Court Park","address":{"line1":"1 Court Road","locality":"Bengaluru","region":"Karnataka",
                "postalCode":"560001","countryCode":"IN"},"latitude":13.0,"longitude":77.6,"venueTimeZone":"Asia/Kolkata"}
                """;
            var created = venueCommand(client, "/api/v1/venues", owner.access(), "draft-1", draft);
            assertThat(created.statusCode()).isEqualTo(201);
            assertThat(venueCommand(client, "/api/v1/venues", owner.access(), "draft-1", draft).body()).isEqualTo(created.body());
            assertThat(venueCommand(client, "/api/v1/venues", owner.access(), "draft-1",
                draft.replace("Court Park", "Another Venue")).statusCode()).isEqualTo(409);
            String id = JsonPath.read(created.body(), "$.venueId");
            UUID venueId = UUID.fromString(id);
            String privatePath = "/api/v1/partner/venues/" + id;
            String reviewPath = "/api/v1/admin/venues/" + id;
            replacePlatformRole(unrelated.userId(), "PARTNER");
            assertThat(call(client, "GET", privatePath, unrelated.access()).statusCode()).isEqualTo(404);
            var ownerVenues = call(client, "GET", "/api/v1/partner/venues", owner.access());
            var outsiderVenues = call(client, "GET", "/api/v1/partner/venues", unrelated.access());
            assertThat(ownerVenues.statusCode()).isEqualTo(200);
            assertThat(outsiderVenues.statusCode()).isEqualTo(200);
            assertThat(ownerVenues.body()).contains(id);
            assertThat(outsiderVenues.body()).isEqualTo("[]");
            var unapproved = venueCommand(client, "/api/v1/venues", unrelated.access(), "unapproved", draft);
            assertThat(unapproved.statusCode()).isEqualTo(403);
            String unapprovedCode = JsonPath.read(unapproved.body(), "$.code");
            assertThat(unapprovedCode).isEqualTo("PARTNER_APPROVAL_REQUIRED");
            assertThat(call(client, "GET", privatePath, owner.access()).statusCode()).isEqualTo(200);
            var submitted = venueCommand(client, privatePath + "/lifecycle", owner.access(), "submit-1",
                "{\"action\":\"SUBMIT\",\"expectedVersion\":0}");
            assertThat(submitted.statusCode()).isEqualTo(200);
            String inReview = JsonPath.read(submitted.body(), "$.approvalState");
            assertThat(inReview).isEqualTo("IN_REVIEW");
            assertThat(call(client, "GET", reviewPath, reviewer.access()).statusCode()).isEqualTo(200);
            String approveVenue = "{\"action\":\"APPROVE\",\"expectedVersion\":1,\"reasonCode\":\"PROFILE_CHECKED\"}";
            assertForbidden(venueCommand(client, reviewPath + "/decisions", owner.access(), "cannot-self", approveVenue));
            assertThat(venueCommand(client, reviewPath + "/decisions", reviewer.access(), "stale",
                approveVenue.replace(":1", ":0")).statusCode()).isEqualTo(409);
            var reviewed = venueCommand(client, reviewPath + "/decisions", reviewer.access(), "review-1", approveVenue);
            assertThat(reviewed.statusCode()).isEqualTo(200);
            String state = JsonPath.read(reviewed.body(), "$.approvalState");
            String publication = JsonPath.read(reviewed.body(), "$.publicationState");
            assertThat(state).isEqualTo("APPROVED");
            assertThat(publication).isEqualTo("DRAFT");
            assertThat(venueCommand(client, reviewPath + "/decisions", reviewer.access(), "review-1", approveVenue).body())
                .isEqualTo(reviewed.body());
            assertThat(jdbc.queryForList("SELECT action FROM venue.onboarding_audit WHERE applicant_id = ? ORDER BY id",
                String.class, owner.userId())).containsExactly("OWNER_APPLIED", "OWNER_APPROVED");
            assertThat(jdbc.queryForList("SELECT action FROM venue.onboarding_audit WHERE venue_id = ? ORDER BY id",
                String.class, venueId)).containsExactly("VENUE_CREATED", "VENUE_SUBMITTED", "VENUE_APPROVED");
            assertThat(jdbc.queryForObject("SELECT actor_id FROM venue.onboarding_audit "
                + "WHERE venue_id = ? AND action = 'VENUE_APPROVED'", UUID.class, venueId)).isEqualTo(reviewer.userId());
            verifyVenuePublication(client, owner, unrelated, venueId);
            verifyVenuePhotos(client, owner, reviewer, unrelated, venueId);
            verifyVenueHours(client, owner, unrelated, venueId);
            verifyChangesRequestedCanBeResubmitted(client, owner, reviewer, venueId);
        }
    }

    private void verifyChangesRequestedCanBeResubmitted(HttpClient client, SignInFixture owner, SignInFixture reviewer,
                                                       UUID id) throws Exception {
        String partner = "/api/v1/partner/venues/" + id;
        String decisions = "/api/v1/admin/venues/" + id + "/decisions";
        var profile = call(client, "GET", partner, owner.access());
        Number version = JsonPath.read(profile.body(), "$.version");
        var submitted = venueCommand(client, partner + "/lifecycle", owner.access(), "resubmit-review",
            "{\"action\":\"SUBMIT\",\"expectedVersion\":%d}".formatted(version.longValue()));
        assertThat(submitted.statusCode()).isEqualTo(200);
        Number submittedVersion = JsonPath.read(submitted.body(), "$.version");
        var changed = venueCommand(client, decisions, reviewer.access(), "changes-requested",
            "{\"action\":\"REQUEST_CHANGES\",\"expectedVersion\":%d,\"reasonCode\":\"UPDATE_ADDRESS\"}"
                .formatted(submittedVersion.longValue()));
        assertThat(changed.statusCode()).isEqualTo(200);
        String state = JsonPath.read(changed.body(), "$.approvalState");
        assertThat(state).isEqualTo("CHANGES_REQUESTED");
        assertThat(call(client, "GET", "/api/v1/venues/" + id, null).statusCode()).isEqualTo(404);
        Number changedVersion = JsonPath.read(changed.body(), "$.version");
        var resubmitted = venueCommand(client, partner + "/lifecycle", owner.access(), "submit-correction",
            "{\"action\":\"SUBMIT\",\"expectedVersion\":%d}".formatted(changedVersion.longValue()));
        assertThat(resubmitted.statusCode()).isEqualTo(200);
        String resubmittedState = JsonPath.read(resubmitted.body(), "$.approvalState");
        assertThat(resubmittedState).isEqualTo("IN_REVIEW");
    }

    private void verifyVenueHours(HttpClient client, SignInFixture owner, SignInFixture outsider, UUID venueId)
        throws Exception {
        String path = "/api/v1/partner/venues/" + venueId;
        String token = owner.access();
        assertThat(profileWrite(client, "PUT", path + "/time-zone", token,
            "{\"timeZone\":\"Invalid/Zone\"}").statusCode()).isEqualTo(400);
        assertThat(profileWrite(client, "PUT", path + "/time-zone", token,
            "{\"timeZone\":\"America/New_York\"}").statusCode()).isEqualTo(204);
        String weekly = """
            {"effectiveFrom":"2030-03-10","windows":[{"day":7,"startMinute":1320,"endMinute":120}]}
            """;
        assertThat(profileWrite(client, "POST", path + "/hours", outsider.access(), weekly).statusCode()).isEqualTo(404);
        String overlap = """
            {"effectiveFrom":"2030-03-10","windows":[{"day":7,"startMinute":1320,"endMinute":120},
              {"day":1,"startMinute":60,"endMinute":180}]}
            """;
        assertThat(profileWrite(client, "POST", path + "/hours", token, overlap).statusCode()).isEqualTo(400);
        assertThat(profileWrite(client, "POST", path + "/hours", token, weekly).statusCode()).isEqualTo(201);
        assertThat(profileWrite(client, "POST", path + "/hours", token, weekly).statusCode()).isEqualTo(409);
        assertThat(profileWrite(client, "PUT", path + "/time-zone", token,
            "{\"timeZone\":\"Asia/Kolkata\"}").statusCode()).isEqualTo(409);
        var sunday = call(client, "GET", path + "/hours?date=2030-03-10", token);
        assertThat(sunday.statusCode()).isEqualTo(200);
        int sundayEnd = JsonPath.read(sunday.body(), "$.hours[0].endMinute");
        assertThat(sundayEnd).isEqualTo(1440);
        var monday = call(client, "GET", path + "/hours?date=2030-03-11", token);
        assertThat(monday.statusCode()).isEqualTo(200);
        int mondayEnd = JsonPath.read(monday.body(), "$.hours[0].endMinute");
        assertThat(mondayEnd).isEqualTo(120);
        String exception = path + "/hours/exceptions/2030-03-11";
        assertThat(profileWrite(client, "PUT", exception, token,
            "{\"closed\":false,\"intervals\":[{\"startMinute\":90,\"endMinute\":150},{\"startMinute\":120,\"endMinute\":180}]}")
            .statusCode()).isEqualTo(400);
        assertThat(profileWrite(client, "PUT", exception, token, "{\"closed\":true,\"intervals\":[]}").statusCode())
            .isEqualTo(204);
        var closedMonday = call(client, "GET", path + "/hours?date=2030-03-11", token);
        boolean overridden = JsonPath.read(closedMonday.body(), "$.exception");
        List<?> closedHours = JsonPath.read(closedMonday.body(), "$.hours");
        assertThat(overridden).isTrue();
        assertThat(closedHours).isEmpty();
        assertThat(profileWrite(client, "PUT", exception, token, """
            {"closed":false,"intervals":[{"startMinute":60,"endMinute":120},{"startMinute":120,"endMinute":180}]}
            """).statusCode()).isEqualTo(204);
        List<?> reopenedHours = JsonPath.read(call(client, "GET", path + "/hours?date=2030-03-11", token).body(), "$.hours");
        assertThat(reopenedHours).hasSize(2);

        String closure = "{\"startsAt\":\"2030-03-11T03:00:00Z\",\"endsAt\":\"2030-03-11T04:00:00Z\",\"reason\":\"Maintenance\"}";
        assertThat(profileWrite(client, "POST", path + "/closures", token,
            closure.replace("04:00:00Z", "02:00:00Z")).statusCode()).isEqualTo(400);
        var created = profileWrite(client, "POST", path + "/closures", token, closure);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(profileWrite(client, "POST", path + "/closures", token, closure).statusCode()).isEqualTo(409);
        String id = JsonPath.read(created.body(), "$.id");
        assertThat(call(client, "GET", path + "/hours?date=2030-03-10", token).body()).contains(id);
        assertThat(call(client, "GET", path + "/hours?date=2030-03-11", token).body()).doesNotContain(id);
        assertThat(call(client, "DELETE", path + "/closures/" + id, outsider.access()).statusCode()).isEqualTo(404);
        assertThat(call(client, "DELETE", path + "/closures/" + id, token).statusCode()).isEqualTo(204);
        assertThat(call(client, "GET", path + "/hours?date=2030-03-10", token).body()).doesNotContain(id);
    }

    private void verifyVenuePhotos(HttpClient client, SignInFixture owner, SignInFixture reviewer,
                                   SignInFixture outsider, UUID venueId) throws Exception {
        var image = new java.awt.image.BufferedImage(4, 3, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var buffer = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", buffer);
        byte[] png = buffer.toByteArray();
        String partner = "/api/v1/partner/venues/" + venueId;
        String publicPath = "/api/v1/venues/" + venueId;
        String upload = partner + "/media";
        assertThat(photoUpload(client, upload, outsider.access(), "image/png", png).statusCode()).isEqualTo(404);
        assertThat(photoUpload(client, upload, owner.access(), "image/jpeg", png).statusCode()).isEqualTo(415);
        assertThat(photoUpload(client, upload, owner.access(), "image/png", new byte[] {1, 2, 3}).statusCode())
            .isEqualTo(415);
        assertThat(photoUpload(client, upload, owner.access(), "image/png", new byte[8 * 1024 * 1024 + 1]).statusCode())
            .isEqualTo(413);
        var photo = photoUpload(client, upload, owner.access(), "image/png", png);
        assertThat(photo.statusCode()).isEqualTo(201);
        assertThat(photoUpload(client, upload, owner.access(), "image/png", png).body()).isEqualTo(photo.body());
        String mediaId = JsonPath.read(photo.body(), "$.mediaId");
        assertThat(photo.headers().firstValue("Location")).contains(upload + "/" + mediaId);
        var privateRead = call(client, "GET", upload + "/" + mediaId, owner.access());
        assertThat(privateRead.statusCode()).isEqualTo(200);
        assertThat(privateRead.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(call(client, "GET", upload + "/" + mediaId, outsider.access()).statusCode()).isEqualTo(404);
        assertThat(call(client, "GET", "/api/v1/admin/venues/" + venueId + "/media/" + mediaId,
            reviewer.access()).statusCode()).isEqualTo(200);
        assertThat(call(client, "GET", publicPath + "/media/" + mediaId, null).statusCode()).isEqualTo(404);
        assertThat(call(client, "GET", partner, owner.access()).body()).contains(mediaId, "Court entrance");
        assertThat(venueCommand(client, partner + "/lifecycle", owner.access(), "photo-submit",
            "{\"action\":\"SUBMIT\",\"expectedVersion\":6}").statusCode()).isEqualTo(200);
        assertThat(venueCommand(client, "/api/v1/admin/venues/" + venueId + "/decisions", reviewer.access(), "photo-review",
            "{\"action\":\"APPROVE\",\"expectedVersion\":7,\"reasonCode\":\"PROFILE_CHECKED\"}").statusCode()).isEqualTo(200);
        assertThat(venueCommand(client, partner + "/lifecycle", owner.access(), "photo-publish",
            "{\"action\":\"PUBLISH\",\"expectedVersion\":8}").statusCode()).isEqualTo(200);
        jdbc.update("""
            INSERT INTO search.indicative_offers (court_id, sport_id, starts_at, price_paise, fresh_until)
            SELECT c.id, cs.sport_id, now() + interval '1 hour', 60000, now() + interval '1 day'
            FROM catalog.courts c
            JOIN catalog.court_sports cs ON cs.court_id = c.id AND cs.enabled
            WHERE c.venue_id = ? AND c.status = 'ACTIVE'
            """, venueId);
        var details = call(client, "GET", publicPath, null);
        assertThat(details.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(details.body(), "$.media[0].mediaId")).isEqualTo(mediaId);
        assertThat((Integer) JsonPath.read(details.body(), "$.indicativePricePaise")).isEqualTo(60000);
        List<String> listedSports = JsonPath.read(details.body(), "$.courts[0].sports");
        assertThat(listedSports).isNotEmpty();
        var picture = client.send(HttpRequest.newBuilder(uri(publicPath + "/media/" + mediaId)).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
        assertThat(picture.statusCode()).isEqualTo(200);
        var decoded = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(picture.body()));
        assertThat(decoded.getWidth()).isEqualTo(4);
        assertThat(decoded.getHeight()).isEqualTo(3);
        assertThat(venueCommand(client, partner + "/lifecycle", owner.access(), "photo-withdraw",
            "{\"action\":\"WITHDRAW\",\"expectedVersion\":9}").statusCode()).isEqualTo(200);
        assertThat(call(client, "GET", publicPath, null).statusCode()).isEqualTo(404);
        assertThat(call(client, "GET", publicPath + "/media/" + mediaId, null).statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> photoUpload(HttpClient client, String path, String token, String type, byte[] bytes)
        throws Exception {
        String boundary = "playslot-test-form";
        var multipart = new java.io.ByteArrayOutputStream();
        multipart.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"altText\"\r\n\r\nCourt entrance\r\n"
            + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"photo\"; filename=\"fixture.png\"\r\n"
            + "Content-Type: " + type + "\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        multipart.write(bytes);
        multipart.write(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", "fixture-photo")
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(multipart.toByteArray())).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void verifyVenuePublication(HttpClient client, SignInFixture owner, SignInFixture outsider, UUID venueId)
        throws Exception {
        String resource = "/api/v1/venues/" + venueId;
        String lifecycle = "/api/v1/partner/venues/" + venueId + "/lifecycle";
        String publish = "{\"action\":\"PUBLISH\",\"expectedVersion\":2}";
        String ownerToken = owner.access();
        assertThat(call(client, "GET", resource, null).statusCode()).isEqualTo(404);
        assertThat(venueCommand(client, lifecycle, outsider.access(), "foreign", publish).statusCode()).isEqualTo(404);
        assertThat(venueCommand(client, lifecycle, ownerToken, "publish", publish).statusCode()).isEqualTo(409);
        assertThat(venueRequest(client, "PATCH", resource, outsider.access(), "foreign-edit",
            "{\"name\":\"Other\",\"expectedVersion\":2}").statusCode()).isEqualTo(404);
        assertThat(venueRequest(client, "PATCH", resource, ownerToken, "partial",
            "{\"latitude\":13,\"expectedVersion\":2}").statusCode()).isEqualTo(400);
        assertThat(venueRequest(client, "PATCH", resource, ownerToken, "range",
            "{\"latitude\":91,\"longitude\":77.6,\"expectedVersion\":2}").statusCode()).isEqualTo(400);
        assertThat(venueRequest(client, "PATCH", resource, ownerToken, "address",
            """
            {"expectedVersion":2,"address":{"line1":"1 Court Road","locality":"Bengaluru",
            "region":"Karnataka","postalCode":"BAD","countryCode":"IN"}}
            """).statusCode()).isEqualTo(400);
        UUID sport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        String courtInput = "{\"name\":\"Court 1\",\"sportIds\":[\"%s\"]}".formatted(sport);
        var created = venueCommand(client, resource + "/courts", ownerToken, "court", courtInput);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(venueCommand(client, resource + "/courts", ownerToken, "court", courtInput).body())
            .isEqualTo(created.body());
        String courtId = JsonPath.read(created.body(), "$.courtId");
        UUID secondSport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'football'", UUID.class);
        var turf = venueCommand(client, resource + "/courts", ownerToken, "turf", """
            {"name":"Practice turf","resourceType":"TURF","surface":"Artificial grass","capacity":20,
             "indoor":false,"status":"INACTIVE","sportIds":["%s","%s"]}
            """.formatted(sport, secondSport));
        assertThat(turf.statusCode()).isEqualTo(201);
        String turfId = JsonPath.read(turf.body(), "$.courtId");
        String scopedCourts = "/api/v1/partner/venues/" + venueId + "/courts";
        var courtList = call(client, "GET", scopedCourts, ownerToken);
        assertThat(courtList.statusCode()).isEqualTo(200);
        List<String> resourceTypes = JsonPath.read(courtList.body(), "$[*].resourceType");
        assertThat(resourceTypes).containsExactly("COURT", "TURF");
        assertThat(call(client, "GET", scopedCourts, outsider.access()).statusCode()).isEqualTo(404);
        assertThat(venueCommand(client, lifecycle, ownerToken, "publish", publish).statusCode()).isEqualTo(200);
        assertThat(venueRequest(client, "PATCH", resource + "/courts/" + courtId, ownerToken, "last-active",
            "{\"status\":\"INACTIVE\",\"expectedVersion\":0}").statusCode()).isEqualTo(409);
        String tuneTurf = "{\"status\":\"ACTIVE\",\"capacity\":24,\"expectedVersion\":0,\"sportIds\":[\"%s\"]}"
            .formatted(secondSport);
        assertThat(venueRequest(client, "PATCH", resource + "/courts/" + turfId, outsider.access(), "outside",
            tuneTurf).statusCode()).isEqualTo(404);
        var changed = venueRequest(client, "PATCH", resource + "/courts/" + turfId, ownerToken, "tune", tuneTurf);
        assertThat(changed.statusCode()).isEqualTo(200);
        int revisedCapacity = JsonPath.read(changed.body(), "$.capacity");
        List<String> revisedSports = JsonPath.read(changed.body(), "$.sportIds");
        assertThat(revisedCapacity).isEqualTo(24);
        assertThat(revisedSports).containsExactly(secondSport.toString());
        assertThat(jdbc.queryForObject("SELECT enabled FROM catalog.court_sports WHERE court_id = ? AND sport_id = ?",
            Boolean.class, UUID.fromString(turfId), sport)).isFalse();
        var publicVenue = call(client, "GET", resource, null);
        assertThat(publicVenue.statusCode()).isEqualTo(200);
        assertThat(publicVenue.body()).contains("Court Park").doesNotContain("approvalState", "publicationState", "version");
        assertThat(venueRequest(client, "PATCH", resource, ownerToken, "published-edit",
            "{\"name\":\"Blocked\",\"expectedVersion\":3}").statusCode()).isEqualTo(409);
        assertThat(venueCommand(client, lifecycle, ownerToken, "withdraw",
            "{\"action\":\"WITHDRAW\",\"expectedVersion\":3}").statusCode()).isEqualTo(200);
        assertThat(call(client, "GET", resource, null).statusCode()).isEqualTo(404);
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM catalog.courts c JOIN booking.court_inventory_gates g ON g.court_id = c.id
            WHERE c.venue_id = ? AND c.id = ?
            """, Integer.class, venueId, UUID.fromString(courtId))).isEqualTo(1);
        var edited = venueRequest(client, "PATCH", resource, ownerToken, "edit",
            "{\"name\":\" Renovated Court Park \",\"latitude\":12.9,\"longitude\":77.7,\"expectedVersion\":4}");
        assertThat(edited.statusCode()).isEqualTo(200);
        assertThat(edited.body()).contains("Renovated Court Park", "NOT_SUBMITTED", "WITHDRAWN");
        assertThat(venueCommand(client, lifecycle, ownerToken, "republish",
            "{\"action\":\"PUBLISH\",\"expectedVersion\":5}").statusCode()).isEqualTo(409);
    }

    private void grantOnboardingReviewer(UUID userId) {
        jdbc.update("INSERT INTO identity.user_roles (user_id, role_code, created_at, updated_at) VALUES (?, 'ADMIN', now(), now())",
            userId);
        jdbc.update("INSERT INTO venue.onboarding_reviewers (user_id) VALUES (?)", userId);
    }

    private HttpResponse<String> venueCommand(HttpClient client, String path, String token, String key, String body)
        throws Exception {
        return venueRequest(client, "POST", path, token, key, body);
    }

    private HttpResponse<String> venueRequest(HttpClient client, String method, String path, String token, String key,
                                              String body) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token).header("Idempotency-Key", key)
            .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void appliesMigrationsAndEnablesExtensionsOnCleanPostgresql() {
        assertThat(jdbc.queryForList("""
            SELECT version FROM flyway.flyway_schema_history
            WHERE success AND version IS NOT NULL ORDER BY installed_rank
            """, String.class)).startsWith("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30", "31", "32", "33", "34", "35", "36", "37", "38");
        assertThat(jdbc.queryForList("""
            SELECT extname FROM pg_extension WHERE extname IN ('postgis', 'btree_gist')
            """, String.class)).containsExactlyInAnyOrder("postgis", "btree_gist");
        assertThat(jdbc.queryForList("SELECT nspname FROM pg_namespace", String.class))
            .contains("identity", "venue", "catalog", "availability", "pricing", "booking", "payment");
        assertThat(jdbc.queryForObject(
            "SELECT public.ST_SRID(public.ST_SetSRID(public.ST_MakePoint(77.6, 13.0), 4326))",
            Integer.class
        )).isEqualTo(4326);
    }

    @Test
    @Transactional
    void readsNormalizedUsersAndOnlyActiveRoleGrants() {
        UserEntity user = createUser("  Player@Example.Test  ");
        assertThat(roles.findAll()).hasSize(3);
        assertThat(roles.findById(RoleEntity.Code.CUSTOMER)).isPresent();
        var active = new UserRoleId(user.id(), RoleEntity.Code.CUSTOMER);
        var revoked = new UserRoleId(user.id(), RoleEntity.Code.PARTNER);
        grants.saveAndFlush(new UserRoleEntity(active, null, NOW));
        var ended = new UserRoleEntity(revoked, user.id(), NOW);
        ended.revoke(NOW.plusSeconds(10));
        grants.saveAndFlush(ended);
        entityManager.clear();

        assertThat(users.findByEmail(" PLAYER@example.test ")).hasValueSatisfying(saved -> {
            assertThat(saved.emailNormalized()).isEqualTo("player@example.test");
            assertThat(saved.status()).isEqualTo(UserEntity.Status.ACTIVE);
            assertThat(saved.createdAt()).isEqualTo(NOW);
        });
        assertThat(grants.findByIdUserIdAndRevokedAtIsNull(user.id()))
            .extracting(UserRoleEntity::id).containsExactly(active);
    }

    @Test
    @Transactional
    void rejectsDuplicateNormalizedEmails() {
        createUser("dupe@example.test");
        rejectedWith("23505", () -> createUser(" DUPE@EXAMPLE.TEST "));
    }

    @Test
    @Transactional
    void rejectsNoncanonicalEmailInDirectDatabaseWrites() {
        rejectedWith("23514", () -> jdbc.update("""
            INSERT INTO identity.users (id, email_normalized, password_hash, status, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """, UUID.randomUUID(), "Mixed@Example.Test", FIXTURE_HASH));
    }

    @Test
    @Transactional
    void rejectsAnUnsupportedAccountState() {
        rejectedWith("23514", () -> jdbc.update("""
            INSERT INTO identity.users (id, email_normalized, password_hash, status, created_at, updated_at)
            VALUES (?, ?, ?, 'UNKNOWN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """, UUID.randomUUID(), "status@example.test", FIXTURE_HASH));
    }

    @Test
    @Transactional
    void retainsConsumedTokensAndLoadsTheirSuccessors() {
        var session = createSession(createUser("rotation@example.test").id());
        var first = createToken(session.id(), 1, null);
        first.recordConsumption(NOW.plusSeconds(10));
        tokens.saveAndFlush(first);
        var successor = createToken(session.id(), 2, first.id());
        entityManager.clear();

        assertThat(sessions.findByUserId(session.userId())).singleElement().satisfies(saved -> {
            assertThat(saved.id()).isEqualTo(session.id());
            assertThat(saved.idleExpiresAt()).isBefore(saved.absoluteExpiresAt());
        });
        assertThat(tokens.findByCredentialDigest(digest(1)))
            .hasValueSatisfying(saved -> assertThat(saved.consumedAt()).isEqualTo(NOW.plusSeconds(10)));
        assertThat(tokens.findByCredentialDigest(digest(2))).hasValueSatisfying(saved -> {
            assertThat(saved.id()).isEqualTo(successor.id());
            assertThat(saved.sessionId()).isEqualTo(session.id());
            assertThat(saved.predecessorId()).isEqualTo(first.id());
        });
    }

    @Test
    @Transactional
    void rejectsTwoUnconsumedTokensForOneSession() {
        var session = createSession(createUser("one-token@example.test").id());
        createToken(session.id(), 1, null);
        rejectedWith("23505", () -> createToken(session.id(), 2, null));
    }

    @Test
    @Transactional
    void rejectsTokenPredecessorsFromAnotherSession() {
        UUID userId = createUser("session-scope@example.test").id();
        var first = createToken(createSession(userId).id(), 1, null);
        var secondSession = createSession(userId);
        rejectedWith("23503", () -> createToken(secondSession.id(), 2, first.id()));
    }

    @Test
    @Transactional
    void rejectsAnIdleExpiryAfterTheAbsoluteExpiry() {
        UUID userId = createUser("expiry@example.test").id();
        var invalid = new RefreshSessionEntity(UUID.randomUUID(), userId, NOW,
            NOW.plusSeconds(80), NOW.plusSeconds(60));
        rejectedWith("23514", () -> sessions.saveAndFlush(invalid));
    }

    private UserEntity createUser(String email) {
        return users.saveAndFlush(new UserEntity(UUID.randomUUID(), email,
            FIXTURE_HASH, UserEntity.Status.ACTIVE, NOW));
    }

    @Test
    @Transactional
    void roundTripsVenueGeographyAndRelatedMappings() {
        UUID venueId = createVenue();
        UUID userId = createUser("venue-owner@example.test").id();
        UUID sportId = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        String amenity = "TEST_AMENITY";
        UUID mediaId = UUID.randomUUID();
        entityManager.persist(new AmenityEntity(amenity, NOW));
        entityManager.flush();
        entityManager.persist(new VenueSportEntity(venueId, sportId, NOW));
        entityManager.persist(new VenueAmenityEntity(venueId, amenity, NOW));
        entityManager.persist(new VenueMediaEntity(mediaId, venueId, "venues/test/court.webp",
            VenueMediaEntity.Status.READY, "Outdoor tennis court", 0, NOW));
        entityManager.persist(new VenueMembershipEntity(venueId, userId, VenueMembershipEntity.Role.OWNER, userId, NOW));
        entityManager.flush();
        entityManager.clear();

        var venue = entityManager.find(VenueEntity.class, venueId);
        assertThat(venue.latitude()).isEqualTo(13.0);
        assertThat(venue.longitude()).isEqualTo(77.6);
        assertThat(venue.address().postalCode()).isEqualTo("560001");
        assertThat(venue.timeZone()).isEqualTo("Asia/Kolkata");
        assertThat(entityManager.find(VenueSportEntity.class, new VenueSportEntity.Key(venueId, sportId))).isNotNull();
        assertThat(entityManager.find(VenueAmenityEntity.class, new VenueAmenityEntity.Key(venueId, amenity))).isNotNull();
        assertThat(entityManager.find(VenueMediaEntity.class, mediaId).position()).isZero();
        assertThat(entityManager.find(VenueMembershipEntity.class, new VenueMembershipEntity.Key(venueId, userId)).role())
            .isEqualTo(VenueMembershipEntity.Role.OWNER);
        assertThat(jdbc.queryForObject("""
            SELECT public.ST_SRID(location::public.geometry) = 4326
               AND public.ST_DWithin(location, public.ST_SetSRID(public.ST_MakePoint(77.6,13),4326)::public.geography, 1)
               AND NOT public.ST_DWithin(location, public.ST_SetSRID(public.ST_MakePoint(13,77.6),4326)::public.geography, 1)
            FROM catalog.venues WHERE id = ?
            """, Boolean.class, venueId)).isTrue();
        String locationIndex = jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE schemaname = 'catalog' "
            + "AND indexname = 'venues_visible_location_idx'", String.class);
        assertThat(locationIndex).contains("USING gist (location)", "PUBLISHED", "APPROVED");
    }

    @Test
    @Transactional
    void rejectsPublishingUnapprovedVenue() {
        UUID id = createVenue();
        rejectedWith("23514", () -> jdbc.update("UPDATE catalog.venues SET publication_state = 'PUBLISHED' WHERE id = ?", id));
    }

    @Test
    @Transactional
    void rejectsAssociatingVenueWithMissingSport() {
        UUID id = createVenue();
        rejectedWith("23503", () -> jdbc.update("INSERT INTO catalog.venue_sports VALUES (?, ?, now())", id, UUID.randomUUID()));
    }

    @Test
    @Transactional
    void rejectsPositionForPendingMedia() {
        UUID id = createVenue();
        rejectedWith("23514", () -> jdbc.update("""
            INSERT INTO catalog.venue_media (id, venue_id, storage_key, status, alt_text, position, created_at, updated_at)
            VALUES (?, ?, 'media/pending.webp', 'PENDING', 'Court entrance', 0, now(), now())
            """, UUID.randomUUID(), id));
    }

    @Test
    @Transactional
    void rejectsDuplicateVenueMembership() {
        UUID id = createVenue();
        UUID userId = createUser("duplicate-owner@example.test").id();
        entityManager.persist(new VenueMembershipEntity(id, userId, VenueMembershipEntity.Role.OWNER, userId, NOW));
        entityManager.flush();
        rejectedWith("23505", () -> jdbc.update("""
            INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
            VALUES (?, ?, 'MANAGER', now(), now())
            """, id, userId));
    }

    @Test
    @Transactional
    void findsNearbyPublishedVenuesWithSpheroidalDistanceAndStablePaging() {
        UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID football = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'football'", UUID.class);
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID further = UUID.randomUUID();
        addSearchVenue(first, 12, "PUBLISHED", "ACTIVE", tennis, true);
        addSearchVenue(second, 12, "PUBLISHED", "ACTIVE", tennis, true);
        addSearchVenue(further, 12.01, "PUBLISHED", "ACTIVE", football, true);
        addSearchVenue(UUID.randomUUID(), 12, "DRAFT", "ACTIVE", tennis, true);
        addSearchVenue(UUID.randomUUID(), 12, "WITHDRAWN", "ACTIVE", tennis, true);
        addSearchVenue(UUID.randomUUID(), 12, "PUBLISHED", "INACTIVE", tennis, true);
        addSearchVenue(UUID.randomUUID(), 12, "PUBLISHED", "ACTIVE", tennis, false);
        jdbc.update("UPDATE catalog.sports SET enabled = false WHERE id = ?", tennis);
        assertThat(nearbyVenues.find(searchQuery(1500, tennis, 10, null)).items()).isEmpty();
        jdbc.update("UPDATE catalog.sports SET enabled = true WHERE id = ?", tennis);

        var firstPage = nearbyVenues.find(searchQuery(1500, null, 1, null));
        assertThat(firstPage.items()).containsExactly(
            new NearbyVenues.Venue(first, "Search Venue", 0, null, 0, 12));
        var secondPage = nearbyVenues.find(searchQuery(1500, null, 10, firstPage.nextPosition()));
        assertThat(secondPage.items()).containsExactly(
            new NearbyVenues.Venue(second, "Search Venue", 0, null, 0, 12),
            new NearbyVenues.Venue(further, "Search Venue", 1113, null, 0, 12.01));
        assertThat(secondPage.nextPosition()).isNull();
        assertThat(nearbyVenues.find(searchQuery(1113, football, 10, null)).items()).isEmpty();
        assertThat(nearbyVenues.find(searchQuery(1114, football, 10, null)).items())
            .extracting(NearbyVenues.Venue::venueId)
            .containsExactly(further);
    }

    @Test
    @Transactional
    void searchesAcrossTheAntimeridian() {
        UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID venue = UUID.randomUUID();
        addSearchVenue(venue, -179.995, "PUBLISHED", "ACTIVE", tennis, true);

        assertThat(nearbyVenues.find(new NearbyVenues.Query(0, 179.995, 1114, tennis, 10, null)).items())
            .containsExactly(new NearbyVenues.Venue(venue, "Search Venue", 1113, null, 0, -179.995));
    }

    @Test
    @Transactional
    void includesExactRadiusMatchesWhoseSphericalDistanceExceedsTheRadius() {
        UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID venue = UUID.randomUUID();
        addSearchVenue(venue, 24, "PUBLISHED", "ACTIVE", tennis, true);
        jdbc.update("""
            UPDATE catalog.venues
            SET location = public.ST_Project(location, 999, 0)
            WHERE id = ?
            """, venue);

        assertThat(jdbc.queryForObject("""
            SELECT public.ST_Distance(location, 'SRID=4326;POINT(24 0)'::public.geography, false)
            FROM catalog.venues WHERE id = ?
            """, Double.class, venue)).isGreaterThan(1_000);
        assertThat(nearbyVenues.find(new NearbyVenues.Query(0, 24, 1_000, tennis, 10, null)).items())
            .extracting(NearbyVenues.Venue::venueId).containsExactly(venue);
    }

    @Test
    void anonymousDiscoveryReturnsExactRadiusMatchesAndAnAccurateFirstPageIndicator() throws Exception {
        UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID football = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'football'", UUID.class);
        var ids = java.util.stream.IntStream.rangeClosed(1, 25)
            .mapToObj(index -> new UUID(0xc9efbda7b9314a22L, index)).toList();
        var fixture = new TransactionTemplate(transactions);
        fixture.executeWithoutResult(status -> {
            for (UUID id : ids.subList(0, 20)) {
                addSearchVenue(id, 64, "PUBLISHED", "ACTIVE", tennis, true);
            }
            addSearchVenue(ids.get(20), 64.01, "PUBLISHED", "ACTIVE", tennis, true);
            addSearchVenue(ids.get(21), 64.01, "PUBLISHED", "ACTIVE", football, true);
            addSearchVenue(ids.get(22), 64, "DRAFT", "ACTIVE", tennis, true);
            addSearchVenue(ids.get(23), 64, "WITHDRAWN", "ACTIVE", tennis, true);
            addSearchVenue(ids.get(24), 64, "PUBLISHED", "INACTIVE", tennis, true);
        });
        try (var client = HttpClient.newHttpClient()) {
            String search = "/api/v1/discovery/venues?latitude=0&longitude=64&sportId=";
            var within = call(client, "GET", search + tennis + "&radiusMeters=1113", null);
            assertThat(within.statusCode()).isEqualTo(200);
            List<String> visible = JsonPath.read(within.body(), "$.items[*].venueId");
            assertThat(visible).containsExactlyElementsOf(ids.subList(0, 20).stream().map(UUID::toString).toList());
            assertThat((Boolean) JsonPath.read(within.body(), "$.hasMore")).isFalse();

            var lookahead = call(client, "GET", search + tennis + "&radiusMeters=1114", null);
            assertThat(lookahead.statusCode()).isEqualTo(200);
            assertThat((List<?>) JsonPath.read(lookahead.body(), "$.items")).hasSize(20);
            assertThat((Boolean) JsonPath.read(lookahead.body(), "$.hasMore")).isTrue();

            var outside = call(client, "GET", search + football + "&radiusMeters=1113", null);
            assertThat(outside.statusCode()).isEqualTo(200);
            assertThat((List<?>) JsonPath.read(outside.body(), "$.items")).isEmpty();
            var boundary = call(client, "GET", search + football + "&radiusMeters=1114", null);
            assertThat(boundary.statusCode()).isEqualTo(200);
            assertThat((String) JsonPath.read(boundary.body(), "$.items[0].venueId")).isEqualTo(ids.get(21).toString());
            assertThat((Integer) JsonPath.read(boundary.body(), "$.items[0].distanceMeters")).isEqualTo(1113);
            assertThat((Double) JsonPath.read(boundary.body(), "$.items[0].longitude")).isEqualTo(64.01);
            assertThat((Boolean) JsonPath.read(boundary.body(), "$.hasMore")).isFalse();

            for (int invalidRadius : new int[] {0, 50_001}) {
                assertThat(call(client, "GET", search + tennis + "&radiusMeters=" + invalidRadius, null).statusCode())
                    .isEqualTo(400);
            }
        } finally {
            fixture.executeWithoutResult(status -> {
                for (UUID id : ids) {
                    jdbc.update("""
                        DELETE FROM catalog.court_sports
                        WHERE court_id IN (SELECT id FROM catalog.courts WHERE venue_id = ?)
                        """, id);
                    jdbc.update("DELETE FROM catalog.courts WHERE venue_id = ?", id);
                    jdbc.update("DELETE FROM catalog.venues WHERE id = ?", id);
                }
            });
        }
    }

    private NearbyVenues.Query searchQuery(int radius, UUID sport, int limit, NearbyVenues.Position after) {
        return new NearbyVenues.Query(0, 12, radius, sport, limit, after);
    }

    @Test
    @Transactional
    void combinesCourtSportAmenitiesPriceAndDistanceWithStablePricePages() {
        UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID football = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'football'", UUID.class);
        UUID cheap = UUID.randomUUID();
        UUID expensive = UUID.randomUUID();
        UUID unpriced = UUID.randomUUID();
        UUID wrongType = UUID.randomUUID();
        UUID missingAmenity = UUID.randomUUID();
        UUID far = UUID.randomUUID();
        addTurfOffer(cheap, 21.002, tennis, 1500, true);
        addTurfOffer(expensive, 21.001, tennis, 2000, true);
        addTurfOffer(unpriced, 21, tennis, 1, false);
        addTurfOffer(wrongType, 21, football, 10, true);
        jdbc.update("""
            INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at)
            VALUES (?, ?, 'Tennis Court', 'ACTIVE', now(), now())
            """, wrongType, wrongType);
        jdbc.update("INSERT INTO catalog.court_sports (court_id, sport_id) VALUES (?, ?)", wrongType, tennis);
        addTurfOffer(missingAmenity, 21, tennis, 10, true);
        jdbc.update("DELETE FROM catalog.venue_amenities WHERE venue_id = ? AND amenity_code = 'LIGHTING'", missingAmenity);
        addTurfOffer(far, 21.02, tennis, 10, true);

        var ascending = nearbyVenues.find(filteredSearch(tennis, 1500L, 2000L, NearbyVenues.Sort.PRICE_ASC, 1, null));
        assertThat(ascending.items()).containsExactly(new NearbyVenues.Venue(cheap, "Search Venue", 223, 1500L, 0, 21.002));
        assertThat(ascending.nextPosition()).isNotNull();
        var remainder = nearbyVenues.find(filteredSearch(tennis, 1500L, 2000L, NearbyVenues.Sort.PRICE_ASC, 1,
            ascending.nextPosition()));
        assertThat(remainder.items()).containsExactly(new NearbyVenues.Venue(expensive, "Search Venue", 111, 2000L, 0, 21.001));
        assertThat(remainder.nextPosition()).isNull();

        var descending = nearbyVenues.find(filteredSearch(tennis, null, null, NearbyVenues.Sort.PRICE_DESC, 10, null));
        assertThat(descending.items()).extracting(NearbyVenues.Venue::venueId)
            .containsExactly(expensive, cheap, unpriced);
        assertThat(descending.items().getLast().indicativePricePaise()).isNull();
        var distance = nearbyVenues.find(filteredSearch(tennis, null, null, NearbyVenues.Sort.DISTANCE_ASC, 10, null));
        assertThat(distance.items()).extracting(NearbyVenues.Venue::venueId)
            .containsExactly(unpriced, expensive, cheap);
        jdbc.update("UPDATE catalog.amenities SET active = false WHERE code = 'LIGHTING'");
        assertThat(nearbyVenues.find(filteredSearch(tennis, null, null, NearbyVenues.Sort.DISTANCE_ASC, 10, null))
            .items()).isEmpty();
    }

    private NearbyVenues.Query filteredSearch(UUID sport, Long min, Long max, NearbyVenues.Sort sort, int limit,
        NearbyVenues.Position after) {
        return new NearbyVenues.Query(0, 21, 1000, sport, NearbyVenues.CourtType.TURF,
            List.of("PARKING", "LIGHTING", "PARKING"), min, max, sort, limit, after);
    }

    private void addTurfOffer(UUID venue, double longitude, UUID sport, long price, boolean fresh) {
        UUID court = addSearchVenue(venue, longitude, "PUBLISHED", "ACTIVE", sport, true);
        jdbc.update("UPDATE catalog.courts SET resource_type = 'TURF' WHERE id = ?", court);
        jdbc.update("""
            INSERT INTO catalog.venue_amenities (venue_id, amenity_code, created_at)
            VALUES (?, 'PARKING', now()), (?, 'LIGHTING', now())
            """, venue, venue);
        jdbc.update("""
            INSERT INTO search.indicative_offers (court_id, sport_id, starts_at, price_paise, fresh_until)
            VALUES (?, ?, now() + interval '1 hour', ?, now() + CAST(? AS interval))
            """, court, sport, price, fresh ? "1 day" : "-1 day");
    }

    private UUID addSearchVenue(UUID id, double longitude, String publication, String courtStatus, UUID sport,
        boolean enabled) {
        jdbc.update("""
            INSERT INTO catalog.venues (id, name, address_line_1, locality, region, postal_code, country_code,
                location, time_zone, publication_state, approval_state, created_at, updated_at)
            VALUES (?, 'Search Venue', '1 Court Road', 'Test', 'Test', '00000', 'IN',
                public.ST_SetSRID(public.ST_MakePoint(?, 0), 4326)::public.geography, 'UTC', ?, 'APPROVED', now(), now())
            """, id, longitude, publication);
        UUID courtId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at)
            VALUES (?, ?, 'Search Court', ?, now(), now())
            """, courtId, id, courtStatus);
        jdbc.update("INSERT INTO catalog.court_sports (court_id, sport_id, enabled) VALUES (?, ?, ?)",
            courtId, sport, enabled);
        return courtId;
    }

    private UUID createVenue() {
        UUID id = UUID.randomUUID();
        var address = new VenueEntity.Address("1 Court Road", null, "Bengaluru", "Karnataka", "560001", "IN");
        entityManager.persist(new VenueEntity(id, "Court Park", address, 13.0, 77.6, java.time.ZoneId.of("Asia/Kolkata"), NOW));
        entityManager.flush();
        return id;
    }

    @Test
    @Transactional
    void postgresRejectsOverlappingWeeklyWindowsAndAcceptsAdjacentWindows() {
        UUID venueId = createVenue();
        UUID scheduleId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            VALUES (?, ?, 1, DATE '2030-03-10', 'Asia/Kolkata')
            """, scheduleId, venueId);
        String insert = """
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, 1, ?, ?)
            """;
        assertThat(jdbc.update(insert, scheduleId, 60, 120)).isEqualTo(1);
        assertThat(jdbc.update(insert, scheduleId, 120, 180)).isEqualTo(1);
        rejectedWith("23P01", () -> jdbc.update(insert, scheduleId, 119, 121));
    }

    @ParameterizedTest
    @CsvSource({
        "2030-01-01T10:00:00Z, 2030-01-01T10:00:00Z",
        "2030-01-01T11:00:00Z, 2030-01-01T10:00:00Z",
        "-infinity, 2030-01-01T10:00:00Z",
        "2030-01-01T10:00:00Z, infinity"
    })
    @Transactional
    void rejectsEmptyReversedAndInfiniteSlotIntervals(String start, String end) {
        UUID court = createSlotCourt(createVenue());
        rejectedWith("23514", () -> insertSlot(court, start, end, null));
    }

    @Test
    @Transactional
    void acceptsAdjacentAndDifferentCourtSlotsButRejectsSameCourtOverlap() {
        UUID venue = createVenue();
        UUID court = createSlotCourt(venue);
        UUID anotherCourt = createSlotCourt(venue);
        insertSlot(court, "2030-01-01T10:00:00Z", "2030-01-01T11:00:00Z", 60_000L);
        insertSlot(court, "2030-01-01T11:00:00Z", "2030-01-01T12:00:00Z", null);
        insertSlot(anotherCourt, "2030-01-01T10:30:00Z", "2030-01-01T11:30:00Z", 0L);
        rejectedWith("23P01", () ->
            insertSlot(court, "2030-01-01T10:30:00Z", "2030-01-01T11:30:00Z", 30_000L));
    }

    @Test
    @Transactional
    void retainsWithdrawnSlotHistoryWithoutAllowingConflictingReactivation() {
        UUID court = createSlotCourt(createVenue());
        UUID old = insertSlot(court, "2030-01-01T10:00:00Z", "2030-01-01T11:00:00Z", null);
        assertThat(jdbc.update("""
            UPDATE availability.slots SET status = 'WITHDRAWN', withdrawn_at = now() WHERE id = ?
            """, old)).isEqualTo(1);
        insertSlot(court, "2030-01-01T10:00:00Z", "2030-01-01T10:30:00Z", 9007199254740991L);
        rejectedWith("23P01", () -> jdbc.update("""
            UPDATE availability.slots SET status = 'ACTIVE', withdrawn_at = NULL WHERE id = ?
            """, old));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 9007199254740992L})
    @Transactional
    void rejectsPriceOutsideSupportedPaiseRange(long price) {
        UUID court = createSlotCourt(createVenue());
        rejectedWith("23514", () ->
            insertSlot(court, "2030-01-01T10:00:00Z", "2030-01-01T11:00:00Z", price));
    }

    @Test
    @Transactional
    void rejectsSlotWithoutPhysicalCourt() {
        rejectedWith("23503", () ->
            insertSlot(UUID.randomUUID(), "2030-01-01T10:00:00Z", "2030-01-01T11:00:00Z", null));
    }

    @Test
    @Transactional
    void regeneratesAnOvernightCourtWithoutDuplicatesAndPreservesExistingInventory() {
        UUID venue = createVenue();
        UUID court = createSlotCourt(venue);
        UUID schedule = UUID.randomUUID();
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        LocalDate date = LocalDate.now(zone).plusDays(3);
        LocalDate nextDate = date.plusDays(1);
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
        jdbc.update("""
            INSERT INTO catalog.court_sports (court_id, sport_id)
            SELECT ?, id FROM catalog.sports WHERE code = 'tennis'
            """, court);
        jdbc.update("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            VALUES (?, ?, 1, ?, 'Asia/Kolkata')
            """, schedule, venue, date);
        jdbc.update("""
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, ?, 1380, 1440), (?, ?, 0, 60)
            """, schedule, date.getDayOfWeek().getValue(), schedule, nextDate.getDayOfWeek().getValue());
        jdbc.update("""
            INSERT INTO availability.court_slot_grids (court_id, effective_from, duration_minutes)
            VALUES (?, ?, 30)
            """, court, date);

        // Model inventory predating the generator, with a price that must survive regeneration.
        Instant localMidnight = nextDate.atStartOfDay(zone).toInstant();
        UUID preserved = insertSlot(court, localMidnight.toString(), localMidnight.plusSeconds(1800).toString(), 1200L);
        assertThat(generator.generate(court, date)).isEqualTo(new GenerateSlots.Result(2, 0));
        assertThat(generator.generate(court, nextDate)).isEqualTo(new GenerateSlots.Result(1, 0));
        var initial = generatedSlotIds(court);
        assertThat(initial).hasSize(3);
        assertThat(jdbc.queryForObject("""
            SELECT min(starts_at) FROM availability.slots WHERE court_id = ?
            """, java.time.OffsetDateTime.class, court).toInstant()).isEqualTo(localMidnight.minusSeconds(3600));
        assertThat(generator.generate(court, date)).isEqualTo(new GenerateSlots.Result(0, 0));
        assertThat(generator.generate(court, nextDate)).isEqualTo(new GenerateSlots.Result(0, 0));
        assertThat(generatedSlotIds(court)).isEqualTo(initial);

        UUID closure = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO catalog.venue_closures (id, venue_id, court_id, starts_at, ends_at, reason)
            VALUES (?, ?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), 'Fixture closure')
            """, closure, venue, court, localMidnight.minusSeconds(300).toString(),
            localMidnight.plusSeconds(300).toString());
        assertThat(generator.generate(court, date)).isEqualTo(new GenerateSlots.Result(0, 1));
        jdbc.update("""
            INSERT INTO catalog.venue_date_exceptions (venue_id, local_date, closed) VALUES (?, ?, true)
            """, venue, nextDate);
        assertThat(generator.generate(court, nextDate)).isEqualTo(new GenerateSlots.Result(0, 1));
        assertThat(jdbc.queryForObject("SELECT status FROM availability.slots WHERE id = ?", String.class, preserved))
            .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT price_paise FROM availability.slots WHERE id = ?", Long.class, preserved))
            .isEqualTo(1200L);

        jdbc.update("UPDATE catalog.venue_closures SET cancelled_at = now() WHERE id = ?", closure);
        jdbc.update("DELETE FROM catalog.venue_date_exceptions WHERE venue_id = ? AND local_date = ?", venue, nextDate);
        assertThat(generator.generate(court, date)).isEqualTo(new GenerateSlots.Result(1, 0));
        assertThat(generator.generate(court, nextDate)).isEqualTo(new GenerateSlots.Result(1, 0));
        assertThat(generatedSlotIds(court)).isEqualTo(initial);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM availability.slots WHERE court_id = ?", Integer.class, court))
            .isEqualTo(4);
    }

    private List<UUID> generatedSlotIds(UUID court) {
        return jdbc.queryForList("""
            SELECT id FROM availability.slots
            WHERE court_id = ? AND generated_on IS NOT NULL AND status = 'ACTIVE' ORDER BY starts_at
            """, UUID.class, court);
    }

    @Test
    void configuresScopedPricingAndEvaluatesLocalPrecedenceWithoutProration() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var owner = registerAndLogin(client);
            var outsider = registerAndLogin(client);
            replacePlatformRole(owner.userId(), "PARTNER");
            replacePlatformRole(outsider.userId(), "PARTNER");
            UUID venue = UUID.randomUUID();
            UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
            UUID court = addSearchVenue(venue, 77.6, "DRAFT", "ACTIVE", tennis, true);
            jdbc.update("UPDATE catalog.venues SET time_zone = 'Asia/Kolkata' WHERE id = ?", venue);
            jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
            jdbc.update("""
                INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
                VALUES (?, ?, 'OWNER', now(), now())
                """, venue, owner.userId());
            ZoneId zone = ZoneId.of("Asia/Kolkata");
            LocalDate friday = LocalDate.now(zone).with(TemporalAdjusters.next(DayOfWeek.FRIDAY));
            String path = "/api/v1/partner/venues/" + venue + "/courts/" + court + "/price-rules/" + tennis + "/";
            String rules = """
                {"durationMinutes":30,"basePaise":1000,"weekdayPaise":2000,"weekendPaise":3000,
                 "peaks":[{"isoWeekday":5,"startMinute":1080,"endMinute":1140,"pricePaise":5000}]}
                """;
            assertThat(profileWrite(client, "PUT", path + friday, outsider.access(), rules).statusCode()).isEqualTo(404);
            assertThat(profileWrite(client, "PUT", path + friday, owner.access(),
                rules.replace("1000", "1000.5")).statusCode()).isEqualTo(400);
            assertThat(profileWrite(client, "PUT", path + friday, owner.access(), rules.replace(
                "\"pricePaise\":5000}]", """
                "pricePaise":5000},{"isoWeekday":5,"startMinute":1100,"endMinute":1150,"pricePaise":6000}]
                """.strip())).statusCode()).isEqualTo(400);
            var configured = profileWrite(client, "PUT", path + friday, owner.access(), rules);
            assertThat(configured.statusCode()).isEqualTo(200);
            assertThat(profileWrite(client, "PUT", path + friday, owner.access(), rules).body())
                .isEqualTo(configured.body());
            assertThat(profileWrite(client, "PUT", path + friday, owner.access(),
                rules.replace("1000", "600")).statusCode()).isEqualTo(409);

            Instant start = friday.atTime(18, 45).atZone(zone).toInstant();
            var twoCells = List.of(priceCell(start, 30), priceCell(start.plusSeconds(1800), 30));
            var quote = pricing.price(court, tennis, twoCells).orElseThrow();
            assertThat(quote.lines()).extracting(PricingRules.Line::kind)
                .containsExactly(PricingRules.RateKind.PEAK, PricingRules.RateKind.WEEKDAY);
            assertThat(quote.totalPaise()).isEqualTo(7000);
            assertThat(pricing.price(court, tennis, twoCells)).contains(quote);
            var saturday = friday.plusDays(1).atTime(18, 45).atZone(zone).toInstant();
            assertThat(pricing.price(court, tennis, List.of(priceCell(saturday, 30))).orElseThrow().totalPaise())
                .isEqualTo(3000);
            Instant fridayLastSlot = friday.atTime(23, 30).atZone(zone).toInstant();
            var midnight = pricing.price(court, tennis, List.of(
                priceCell(fridayLastSlot, 30), priceCell(fridayLastSlot.plusSeconds(1800), 30))).orElseThrow();
            assertThat(midnight.lines()).extracting(PricingRules.Line::kind)
                .containsExactly(PricingRules.RateKind.WEEKDAY, PricingRules.RateKind.WEEKEND);
            assertThat(midnight.totalPaise()).isEqualTo(5000);
            assertThat(pricing.price(court, tennis, List.of(priceCell(start.minusSeconds(86400), 30)))).isEmpty();

            LocalDate monday = friday.plusDays(3);
            assertThat(profileWrite(client, "PUT", path + monday, owner.access(),
                "{\"durationMinutes\":60,\"basePaise\":9007199254740991}").statusCode()).isEqualTo(200);
            Instant mondayStart = monday.atTime(9, 0).atZone(zone).toInstant();
            assertThat(pricing.price(court, tennis, List.of(priceCell(mondayStart, 30)))).isEmpty();
            var base = pricing.price(court, tennis, List.of(priceCell(mondayStart, 60))).orElseThrow();
            assertThat(base.totalPaise()).isEqualTo(PricingRules.MAX_PAISE);
            assertThat(base.lines().getFirst().kind()).isEqualTo(PricingRules.RateKind.BASE);
            assertThatThrownBy(() -> pricing.price(court, tennis,
                List.of(priceCell(mondayStart, 60), priceCell(mondayStart.plusSeconds(3600), 60))))
                .isInstanceOfSatisfying(PricingRules.Rejected.class, rejection ->
                    assertThat(rejection.failure()).isEqualTo(PricingRules.Failure.PRICE_LIMIT));
        }
    }

    @Test
    @Transactional
    void postgresRejectsOverlappingPeakWindowsForOneRevisionAndDay() {
        UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID court = addSearchVenue(UUID.randomUUID(), 70, "DRAFT", "ACTIVE", tennis, true);
        UUID revision = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO pricing.court_rate_revisions (id, court_id, sport_id, effective_from, duration_minutes, base_paise)
            VALUES (?, ?, ?, DATE '2030-01-01', 60, 1000)
            """, revision, court, tennis);
        String peak = """
            INSERT INTO pricing.court_peak_rates (revision_id, iso_weekday, start_minute, end_minute, price_paise)
            VALUES (?, 5, ?, ?, 2000)
            """;
        jdbc.update(peak, revision, 1000, 1100);
        jdbc.update(peak, revision, 1100, 1200);
        rejectedWith("23P01", () -> jdbc.update(peak, revision, 1099, 1101));
    }

    private static PricingRules.Cell priceCell(Instant startsAt, int minutes) {
        return new PricingRules.Cell(startsAt, startsAt.plusSeconds(minutes * 60L));
    }

    @Test
    void publicAvailabilityOmitsBlockedInventoryAndPricesRemainingCells() throws Exception {
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        LocalDate today = LocalDate.now(zone);
        LocalDate date = today.plusDays(2);
        UUID venue = UUID.randomUUID();
        UUID hiddenVenue = UUID.randomUUID();
        UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID court = addSearchVenue(venue, 73, "PUBLISHED", "ACTIVE", tennis, true);
        UUID hiddenCourt = addSearchVenue(hiddenVenue, 73, "DRAFT", "ACTIVE", tennis, true);
        jdbc.update("UPDATE catalog.venues SET time_zone = 'Asia/Kolkata' WHERE id = ?", venue);
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            VALUES (?, ?, 1, ?, 'Asia/Kolkata')
            """, schedule, venue, today);
        jdbc.update("""
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, ?, 540, 840)
            """, schedule, date.getDayOfWeek().getValue());
        jdbc.update("""
            INSERT INTO availability.court_slot_grids (court_id, effective_from, duration_minutes) VALUES (?, ?, 30)
            """, court, today);
        assertThat(generator.generate(court, date).activated()).isEqualTo(10);
        jdbc.update("""
            INSERT INTO pricing.court_rate_revisions (id, court_id, sport_id, effective_from, duration_minutes, base_paise)
            VALUES (?, ?, ?, ?, 30, 5000)
            """, UUID.randomUUID(), court, tennis, today);
        var morning = date.atTime(9, 0).atZone(zone).toInstant();
        String availabilityPath = "/api/v1/courts/" + court + "/slots?date=" + date;
        try (var client = HttpClient.newHttpClient()) {
            assertThat((List<?>) JsonPath.read(call(client, "GET", availabilityPath, null).body(), "$.slots")).hasSize(10);
            assertThat((List<?>) JsonPath.read(call(client, "GET", availabilityPath, null).body(), "$.slots")).hasSize(10);
            if ("true".equals(System.getenv("PLAYSLOT_SLOT_CACHE_ENABLED"))) {
                assertThat(metrics.get("playslot.slots.cache.reads").tag("outcome", "hit").counter().count())
                    .isGreaterThan(0);
            }
            addAvailabilityClaim(court, "HELD", morning, "now() + interval '1 hour'", "null");
            List<String> afterHold = JsonPath.read(call(client, "GET", availabilityPath, null).body(), "$.slots[*].startsAt");
            assertThat(afterHold).hasSize(9).doesNotContain(morning.toString());
        }
        UUID previousCacheVersion = jdbc.queryForObject("""
            SELECT version FROM availability.court_slot_cache_versions WHERE court_id = ?
            """, UUID.class, court);
        jdbc.update("""
            UPDATE availability.slots SET status = 'WITHDRAWN', withdrawn_at = now()
            WHERE court_id = ? AND starts_at = CAST(? AS timestamptz)
            """, court, morning.plusSeconds(12600).toString());
        assertThat(jdbc.queryForObject("""
            SELECT version FROM availability.court_slot_cache_versions WHERE court_id = ?
            """, UUID.class, court)).isNotEqualTo(previousCacheVersion);
        addAvailabilityClaim(court, "BOOKED", morning.plusSeconds(1800), "null", "null");
        rejectedWith("23P01", () -> addAvailabilityClaim(court, "BOOKED", morning.plusSeconds(1800), "null", "null"));
        addAvailabilityClaim(court, "MAINTENANCE", morning.plusSeconds(3600), "null", "null");
        addAvailabilityClaim(court, "HELD", morning.plusSeconds(9000), "now() - interval '1 hour'", "null");
        addAvailabilityClaim(court, "BOOKED", morning.plusSeconds(10800), "null", "now()");
        jdbc.update("""
            INSERT INTO catalog.venue_closures (id, venue_id, court_id, starts_at, ends_at, reason)
            VALUES (?, ?, NULL, CAST(? AS timestamptz), CAST(? AS timestamptz), 'Venue fixture'),
                   (?, ?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), 'Court fixture')
            """, UUID.randomUUID(), venue, morning.plusSeconds(5500).toString(), morning.plusSeconds(5550).toString(),
            UUID.randomUUID(), venue, court, morning.plusSeconds(7300).toString(), morning.plusSeconds(7350).toString());
        jdbc.update("INSERT INTO catalog.venue_date_exceptions (venue_id, local_date, closed) VALUES (?, ?, false)", venue, date);
        jdbc.update("""
            INSERT INTO catalog.venue_exception_windows (venue_id, local_date, opens_minute, closes_minute)
            VALUES (?, ?, 540, 780)
            """, venue, date);

        try (var client = HttpClient.newHttpClient()) {
            String venuePath = "/api/v1/venues/" + venue + "/availability?date=" + date;
            var response = call(client, "GET", venuePath + "&sportId=" + tennis, null);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            List<String> starts = JsonPath.read(response.body(), "$.courts[0].slots[*].startsAt");
            assertThat(starts).containsExactly(morning.plusSeconds(9000).toString(), morning.plusSeconds(10800).toString());
            assertThat((Integer) JsonPath.read(response.body(), "$.courts[0].slots[0].pricePaise")).isEqualTo(5000);
            assertThat((Integer) JsonPath.read(response.body(), "$.courts[0].slots[0].durationMinutes")).isEqualTo(30);
            assertThat((String) JsonPath.read(response.body(), "$.courts[0].slots[0].status")).isEqualTo("AVAILABLE");
            assertThat((Boolean) JsonPath.read(response.body(), "$.courts[0].slots[0].available")).isTrue();

            String courtPath = "/api/v1/courts/" + court + "/slots";
            var bounded = call(client, "GET", courtPath + "?from=" + morning.plusSeconds(9000)
                + "&to=" + morning.plusSeconds(10800), null);
            assertThat(bounded.statusCode()).isEqualTo(200);
            assertThat((List<?>) JsonPath.read(bounded.body(), "$.slots")).hasSize(1);
            var past = call(client, "GET", courtPath + "?date=" + today.minusDays(1), null);
            assertThat(past.statusCode()).isEqualTo(200);
            assertThat((List<?>) JsonPath.read(past.body(), "$.slots")).isEmpty();
            assertThat(call(client, "GET", courtPath + "?from=" + morning + "&to=" + morning, null).statusCode())
                .isEqualTo(422);
            assertThat(call(client, "GET", venuePath + "&courtId=" + hiddenCourt, null).statusCode()).isEqualTo(404);
            assertThat(call(client, "GET", "/api/v1/courts/" + hiddenCourt + "/slots?date=" + date, null).statusCode())
                .isEqualTo(404);
        }
    }

    @Test
    void ownerCalendarControlsPreserveClaimsAndAuditOnlyCommittedChanges() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var owner = registerAndLogin(client);
            var outsider = registerAndLogin(client);
            replacePlatformRole(owner.userId(), "PARTNER");
            replacePlatformRole(outsider.userId(), "PARTNER");
            var zone = ZoneId.of("Asia/Kolkata");
            LocalDate date = LocalDate.now(zone).plusDays(3);
            UUID venue = UUID.randomUUID();
            UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
            UUID court = addSearchVenue(venue, 75, "PUBLISHED", "ACTIVE", tennis, true);
            jdbc.update("UPDATE catalog.venues SET time_zone = 'Asia/Kolkata' WHERE id = ?", venue);
            jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
            jdbc.update("""
                INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
                VALUES (?, ?, 'OWNER', now(), now())
                """, venue, owner.userId());
            UUID schedule = UUID.randomUUID();
            jdbc.update("""
                INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
                VALUES (?, ?, 1, ?, 'Asia/Kolkata')
                """, schedule, venue, date.minusDays(1));
            jdbc.update("""
                INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
                VALUES (?, ?, 540, 780)
                """, schedule, date.getDayOfWeek().getValue());
            jdbc.update("""
                INSERT INTO availability.court_slot_grids (court_id, effective_from, duration_minutes) VALUES (?, ?, 30)
                """, court, date);
            assertThat(generator.generate(court, date).activated()).isEqualTo(8);
            Instant booked = date.atTime(10, 0).atZone(zone).toInstant();
            Instant held = booked.plusSeconds(3600);
            addAvailabilityClaim(court, "BOOKED", booked, "null", "null");
            addAvailabilityClaim(court, "HELD", held, "now() + interval '1 hour'", "null");
            var initialSlots = generatedSlotIds(court);
            String path = "/api/v1/partner/venues/" + venue;
            String exception = path + "/courts/" + court + "/hours/exceptions/" + date;
            String closed = "{\"closed\":true,\"intervals\":[]}";
            assertThat(profileWrite(client, "PUT", exception, outsider.access(), closed).statusCode()).isEqualTo(404);
            assertReserved(profileWrite(client, "PUT", exception, owner.access(), closed));
            assertReserved(profileWrite(client, "PUT", path + "/hours/exceptions/" + date, owner.access(), closed));
            assertReserved(profileWrite(client, "POST", path + "/hours", owner.access(),
                "{\"effectiveFrom\":\"" + date + "\",\"windows\":[]}"));
            assertReserved(profileWrite(client, "POST", path + "/closures", owner.access(),
                closurePayload(null, booked, booked.plusSeconds(1800))));
            assertReserved(profileWrite(client, "POST", path + "/closures", owner.access(),
                closurePayload(court, held, held.plusSeconds(1800))));
            assertReserved(venueRequest(client, "PATCH", "/api/v1/venues/" + venue + "/courts/" + court,
                owner.access(), "occupied-court-inactive", "{\"status\":\"INACTIVE\",\"expectedVersion\":0}"));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM venue.onboarding_audit WHERE venue_id = ?", Integer.class, venue))
                .isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.venue_schedules WHERE venue_id = ?", Integer.class, venue))
                .isEqualTo(1);

            var adjusted = """
                {"closed":false,"intervals":[{"startMinute":600,"endMinute":780}]}
                """;
            assertThat(profileWrite(client, "PUT", exception, owner.access(), adjusted).statusCode()).isEqualTo(204);
            assertThat(profileWrite(client, "PUT", exception, owner.access(), adjusted).statusCode()).isEqualTo(204);
            assertThat(generatedSlotIds(court)).containsExactlyElementsOf(initialSlots.subList(2, 8));
            assertThat(call(client, "DELETE", exception, owner.access()).statusCode()).isEqualTo(204);
            assertThat(generatedSlotIds(court)).containsExactlyElementsOf(initialSlots);

            Instant noon = booked.plusSeconds(7200);
            var blocked = profileWrite(client, "POST", path + "/closures", owner.access(),
                closurePayload(court, noon, noon.plusSeconds(1800)));
            assertThat(blocked.statusCode()).isEqualTo(201);
            String id = JsonPath.read(blocked.body(), "$.id");
            String slots = "/api/v1/courts/" + court + "/slots?date=" + date;
            List<String> blockedStarts = JsonPath.read(call(client, "GET", slots, null).body(), "$.slots[*].startsAt");
            assertThat(blockedStarts).doesNotContain(noon.toString(), booked.toString(), held.toString());
            assertThat(generator.generate(court, date).withdrawn()).isEqualTo(1);
            assertThat(call(client, "DELETE", path + "/closures/" + id, owner.access()).statusCode()).isEqualTo(204);
            assertThat(call(client, "DELETE", path + "/closures/" + id, owner.access()).statusCode()).isEqualTo(204);
            List<String> reopened = JsonPath.read(call(client, "GET", slots, null).body(), "$.slots[*].startsAt");
            assertThat(reopened).contains(noon.toString()).doesNotContain(booked.toString(), held.toString());
            assertThat(generatedSlotIds(court)).containsExactlyElementsOf(initialSlots);

            assertThat(jdbc.queryForList("""
                SELECT action FROM venue.onboarding_audit WHERE venue_id = ? AND actor_id = ?
                    AND schedule_change IS NOT NULL ORDER BY id
                """, String.class, venue, owner.userId())).containsExactly(
                    "COURT_HOURS_EXCEPTION", "COURT_HOURS_EXCEPTION_REMOVED",
                    "VENUE_MAINTENANCE_ADDED", "VENUE_MAINTENANCE_CANCELLED");
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking.court_claims WHERE court_id = ?
                    AND kind IN ('BOOKED', 'HELD') AND released_at IS NULL
                """, Integer.class, court)).isEqualTo(2);
        }
    }

    private static void assertReserved(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("RESERVED_INVENTORY");
    }

    private static String closurePayload(UUID court, Instant start, Instant end) {
        String courtField = court == null ? "" : "\"courtId\":\"" + court + "\",";
        return "{%s\"startsAt\":\"%s\",\"endsAt\":\"%s\",\"reason\":\"Court upkeep\"}"
            .formatted(courtField, start, end);
    }

    private void addAvailabilityClaim(UUID court, String kind, Instant start, String expiry, String release) {
        jdbc.update("""
            INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at, hold_expires_at, released_at)
            VALUES (?, ?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), %s, %s)
            """.formatted(expiry, release), UUID.randomUUID(), court, kind, start.toString(), start.plusSeconds(1800).toString());
    }

    @Test
    void slotSchedulerCoordinatesIndependentConnectionsAndReleasesAfterFailure() throws Exception {
        var first = new PostgresSlotGenerationLock(dataSource);
        var second = new PostgresSlotGenerationLock(dataSource);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var running = executor.submit(() -> first.runIfAcquired(() -> {
                entered.countDown();
                try {
                    if (!release.await(20, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("The competing scheduler did not finish");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(second.runIfAcquired(() -> {
                    throw new AssertionError("Only one scheduler should enter");
                })).isFalse();
            } finally {
                release.countDown();
            }
            assertThat(running.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThatThrownBy(() -> first.runIfAcquired(() -> {
            throw new IllegalStateException("fixture failure");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(second.runIfAcquired(() -> {})).isTrue();
    }

    @Test
    void concurrentWeeklyUpdatesCommitOneCompleteRevisionAndGenerateIdempotently() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var owner = registerAndLogin(client);
            replacePlatformRole(owner.userId(), "PARTNER");
            UUID venue = UUID.randomUUID();
            UUID tennis = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
            UUID court = addSearchVenue(venue, 74, "DRAFT", "ACTIVE", tennis, true);
            jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
            jdbc.update("""
                INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
                VALUES (?, ?, 'OWNER', now(), now())
                """, venue, owner.userId());
            LocalDate date = LocalDate.now(ZoneId.of("UTC")).plusDays(2);
            URI path = uri("/api/v1/partner/venues/" + venue + "/hours");

            java.util.concurrent.CompletableFuture<HttpResponse<String>> first;
            java.util.concurrent.CompletableFuture<HttpResponse<String>> second;
            try (var gate = dataSource.getConnection()) {
                gate.setAutoCommit(false);
                try (var statement = gate.prepareStatement("""
                    SELECT court_id FROM booking.court_inventory_gates WHERE court_id = ? FOR UPDATE
                    """)) {
                    statement.setObject(1, court);
                    try (var row = statement.executeQuery()) {
                        assertThat(row.next()).isTrue();
                    }
                }
                try {
                    first = submitWeeklyUpdate(client, path, owner.access(), date, 600);
                    second = submitWeeklyUpdate(client, path, owner.access(), date, 720);
                    awaitQueuedCalendarWrites();
                } finally {
                    gate.rollback();
                }
            }

            var a = first.get(20, TimeUnit.SECONDS);
            var b = second.get(20, TimeUnit.SECONDS);
            assertThat(List.of(a.statusCode(), b.statusCode())).containsExactlyInAnyOrder(201, 409);
            var rejected = a.statusCode() == 409 ? a : b;
            assertThat((String) JsonPath.read(rejected.body(), "$.code")).isEqualTo("SCHEDULE_CONFLICT");
            int winningMinute = a.statusCode() == 201 ? 600 : 720;
            assertThat(jdbc.queryForList("""
                SELECT w.opens_minute FROM catalog.venue_schedules s
                JOIN catalog.schedule_windows w ON w.schedule_id = s.id
                WHERE s.venue_id = ? AND s.effective_from = ?
                """, Integer.class, venue, date)).containsExactly(winningMinute);
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM venue.onboarding_audit WHERE venue_id = ? AND action = 'VENUE_HOURS_REVISED'
                """, Integer.class, venue)).isEqualTo(1);
            assertThat(generator.generate(court, date)).isEqualTo(new GenerateSlots.Result(1, 0));
            var original = generatedSlotIds(court);
            assertThat(generator.generate(court, date)).isEqualTo(new GenerateSlots.Result(0, 0));
            assertThat(generatedSlotIds(court)).containsExactlyElementsOf(original);
            assertThat(jdbc.queryForObject("""
                SELECT starts_at FROM availability.slots WHERE court_id = ?
                """, java.time.OffsetDateTime.class, court).toInstant())
                .isEqualTo(date.atStartOfDay(ZoneId.of("UTC")).toInstant().plusSeconds(winningMinute * 60L));
        }
    }

    private static java.util.concurrent.CompletableFuture<HttpResponse<String>> submitWeeklyUpdate(
        HttpClient client, URI path, String token, LocalDate date, int minute
    ) {
        String body = """
            {"effectiveFrom":"%s","windows":[{"day":%d,"startMinute":%d,"endMinute":%d}]}
            """.formatted(date, date.getDayOfWeek().getValue(), minute, minute + 60);
        var request = HttpRequest.newBuilder(path).timeout(java.time.Duration.ofSeconds(45))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    private void awaitQueuedCalendarWrites() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        do {
            Integer waiting = jdbc.queryForObject("""
                SELECT count(*) FROM pg_stat_activity
                WHERE wait_event_type = 'Lock' AND query LIKE
                    'SELECT court_id FROM booking.court_inventory_gates WHERE court_id =%FOR UPDATE'
                """, Integer.class);
            if (waiting != null && waiting >= 2) return;
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Both schedule requests should wait on the same court gate");
    }

    @Test
    void customerCheckoutQuotesServerPricesAndCreatesOneOwnedReservation() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var customer = registerAndLogin(client);
            var competitor = registerAndLogin(client);
            var fixture = bookingReadFixture(customer.userId());
            jdbc.update("""
                INSERT INTO pricing.court_rate_revisions
                    (id, court_id, sport_id, effective_from, duration_minutes, base_paise)
                VALUES (?, ?, ?, current_date, 60, 45025)
                """, UUID.randomUUID(), fixture.court(), fixture.sport());
            String selection = """
                {"courtId":"%s","sportId":"%s","slotIds":["%s","%s"]}
                """.formatted(fixture.court(), fixture.sport(), fixture.slots().get(0), fixture.slots().get(1));
            String quoteRoute = "/api/v1/booking-quotes";
            var quote = venueCommand(client, quoteRoute, customer.access(), "quote", selection);
            assertThat(quote.statusCode()).isEqualTo(201);
            assertThat(JsonPath.<Integer>read(quote.body(), "$.amountPaise")).isEqualTo(90050);
            assertThat(JsonPath.<List<Integer>>read(quote.body(), "$.lines[*].amountPaise"))
                .containsExactly(45025, 45025);
            assertThat(venueCommand(client, quoteRoute, customer.access(), "quote", selection).body()).isEqualTo(quote.body());
            var rivalQuote = venueCommand(client, quoteRoute, competitor.access(), "quote", selection);
            assertThat(rivalQuote.statusCode()).isEqualTo(201);

            String id = JsonPath.read(quote.body(), "$.quoteId");
            String request = "{\"quoteId\":\"" + id + "\"}";
            String bookings = "/api/v1/bookings";
            assertThat(venueCommand(client, bookings, competitor.access(), "hold", request).statusCode()).isEqualTo(404);
            var booked = venueCommand(client, bookings, customer.access(), "hold", request);
            assertThat(booked.statusCode()).isEqualTo(201);
            assertThat(JsonPath.<String>read(booked.body(), "$.status")).isEqualTo("PENDING_PAYMENT");
            assertThat(JsonPath.<String>read(booked.body(), "$.holdExpiresAt")).endsWith("Z");
            assertThat(venueCommand(client, bookings, customer.access(), "hold", request).body()).isEqualTo(booked.body());

            String rivalId = JsonPath.read(rivalQuote.body(), "$.quoteId");
            var conflict = venueCommand(client, bookings, competitor.access(), "rival",
                "{\"quoteId\":\"" + rivalId + "\"}");
            assertThat(conflict.statusCode()).isEqualTo(409);
            assertThat(JsonPath.<String>read(conflict.body(), "$.code")).isEqualTo("SLOT_UNAVAILABLE");
            String bookingId = JsonPath.read(booked.body(), "$.bookingId");
            assertThat(call(client, "GET", bookings + "/" + bookingId, customer.access()).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void simultaneousCancellationRetriesReleaseInventoryAndPersistOneRefundEvent() throws Exception {
        try (var client = HttpClient.newHttpClient(); var workers = Executors.newFixedThreadPool(2)) {
            var customer = registerAndLogin(client);
            var fixture = bookingReadFixture(customer.userId());
            UUID slot = fixture.slots().getFirst();
            var hold = reservations.reserve(customer.userId(), "cancel-confirmed-hold", reservationQuote(fixture, slot));
            new TransactionTemplate(transactions).executeWithoutResult(status -> confirmBookingHold(hold.bookingId()));
            String route = cancellationRoute(hold.bookingId());
            String body = "{\"reasonCode\":\"CUSTOMER_REQUEST\"}";
            var start = new CountDownLatch(1);
            java.util.concurrent.Callable<HttpResponse<String>> cancel = () -> {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Cancellation workers did not start");
                }
                return venueCommand(client, route, customer.access(), "cancel-once", body);
            };
            var first = workers.submit(cancel);
            var second = workers.submit(cancel);
            start.countDown();
            var result = first.get(20, TimeUnit.SECONDS);
            var replay = second.get(20, TimeUnit.SECONDS);
            assertThat(result.statusCode()).isEqualTo(201);
            assertThat(replay.statusCode()).isEqualTo(201);
            assertThat(replay.body()).isEqualTo(result.body());
            assertThat(JsonPath.<String>read(result.body(), "$.booking.status")).isEqualTo("CANCELLED");
            assertThat(JsonPath.<Boolean>read(result.body(), "$.refundRequested")).isTrue();
            assertThat(jdbc.queryForList("""
                SELECT event_type FROM booking.outbox_events WHERE booking_id = ?
                """, String.class, hold.bookingId())).containsExactlyInAnyOrder("BOOKING_CANCELLED", "REFUND_REQUIRED");
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking.cancellation_audit WHERE booking_id = ? AND actor_id = ?
                  AND actor_scope = 'CUSTOMER' AND previous_status = 'CONFIRMED' AND refund_required
                """, Integer.class, hold.bookingId(), customer.userId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking.idempotency_records WHERE operation = 'CANCEL' AND target_id = ?
                """, Integer.class, hold.bookingId())).isEqualTo(1);
            var mismatch = venueCommand(client, route, customer.access(), "cancel-once", "{\"reasonCode\":\"OTHER\"}");
            assertThat(mismatch.statusCode()).isEqualTo(409);
            assertThat(JsonPath.<String>read(mismatch.body(), "$.code")).isEqualTo("IDEMPOTENCY_MISMATCH");
            assertThat(venueCommand(client, route, customer.access(), "new-key", body).statusCode()).isEqualTo(409);

            var replacement = reservations.reserve(customer.userId(), "after-cancel", reservationQuote(fixture, slot));
            assertThat(replacement.bookingId()).isNotEqualTo(hold.bookingId());
        }
    }

    @Test
    void cancellationHonorsSnapshotAndVenuePermissions() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var customer = registerAndLogin(client);
            var partner = registerAndLogin(client);
            replacePlatformRole(partner.userId(), "PARTNER");
            var fixture = bookingReadFixture(customer.userId());
            var quote = reservationQuote(fixture, fixture.slots().getFirst());
            var restricted = new ReserveSlots.Quote(quote.id(), quote.customerId(), quote.courtId(), quote.sportId(),
                quote.expiresAt(), quote.items(), "{\"version\":1,\"customerCutoffHours\":120}");
            var hold = reservations.reserve(customer.userId(), "cutoff", restricted);
            new TransactionTemplate(transactions).executeWithoutResult(status -> confirmBookingHold(hold.bookingId()));
            String route = cancellationRoute(hold.bookingId());
            String body = "{\"reasonCode\":\"VENUE_UNAVAILABLE\"}";
            assertThat(venueCommand(client, route, customer.access(), "cutoff", body).statusCode()).isEqualTo(422);
            assertThat(venueCommand(client, route, partner.access(), "cutoff", body).statusCode()).isEqualTo(404);
            assertThat(jdbc.queryForObject("""
                SELECT status FROM booking.bookings WHERE id = ?
                """, String.class, hold.bookingId())).isEqualTo("CONFIRMED");

            UUID venue = jdbc.queryForObject("SELECT venue_id FROM catalog.courts WHERE id = ?", UUID.class, fixture.court());
            jdbc.update("""
                INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
                VALUES (?, ?, 'OPERATOR', now(), now())
                """, venue, partner.userId());
            assertThat(venueCommand(client, route, partner.access(), "cutoff", body).statusCode()).isEqualTo(404);
            jdbc.update("""
                UPDATE venue.venue_memberships SET venue_role = 'MANAGER', updated_at = now()
                WHERE venue_id = ? AND user_id = ?
                """, venue, partner.userId());
            var cancelled = venueCommand(client, route, partner.access(), "cutoff", body);
            assertThat(cancelled.statusCode()).isEqualTo(201);
            assertThat(JsonPath.<Boolean>read(cancelled.body(), "$.refundRequested")).isTrue();
            assertThat(jdbc.queryForObject("""
                SELECT actor_scope FROM booking.cancellation_audit WHERE booking_id = ?
                """, String.class, hold.bookingId())).isEqualTo("VENUE");
        }
    }

    @Test
    void pendingCancellationQueuesNoRefundAndOverdueHoldExpiresInstead() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var customer = registerAndLogin(client);
            var fixture = bookingReadFixture(customer.userId());
            var pending = reservations.reserve(customer.userId(), "pending-cancellation",
                reservationQuote(fixture, fixture.slots().getFirst()));
            String body = "{\"reasonCode\":\"CUSTOMER_REQUEST\"}";
            var result = venueCommand(client, cancellationRoute(pending.bookingId()), customer.access(), "pending", body);
            assertThat(result.statusCode()).isEqualTo(201);
            assertThat(JsonPath.<Boolean>read(result.body(), "$.refundRequested")).isFalse();
            assertThat(jdbc.queryForList("""
                SELECT event_type FROM booking.outbox_events WHERE booking_id = ?
                """, String.class, pending.bookingId())).containsExactly("BOOKING_CANCELLED");

            var due = seedExpiredHold(fixture, fixture.slots().get(1));
            var expired = venueCommand(client, cancellationRoute(due.bookingId()), customer.access(), "expired", body);
            assertThat(expired.statusCode()).isEqualTo(409);
            assertThat(jdbc.queryForObject("SELECT status FROM booking.bookings WHERE id = ?", String.class, due.bookingId()))
                .isEqualTo("EXPIRED");
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking.outbox_events WHERE booking_id = ?
                """, Integer.class, due.bookingId())).isZero();
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking.court_claims WHERE id = ? AND released_at IS NOT NULL
                """, Integer.class, due.claimId())).isEqualTo(1);
        }
    }

    private static String cancellationRoute(UUID bookingId) {
        return "/api/v1/bookings/" + bookingId + "/cancellations";
    }

    @Test
    void bookingReadsScopeCustomerHistoryAndProtectDetails() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var customer = registerAndLogin(client);
            var outsider = registerAndLogin(client);
            var fixture = bookingReadFixture(customer.userId());
            var first = reservations.reserve(customer.userId(), "history-first",
                reservationQuote(fixture, fixture.slots().get(0)));
            var second = reservations.reserve(customer.userId(), "history-second",
                reservationQuote(fixture, fixture.slots().get(1)));
            var outsiderFixture = new ReservationFixture(outsider.userId(), fixture.court(), fixture.sport(), fixture.slots());
            var another = reservations.reserve(outsider.userId(), "history-other",
                reservationQuote(outsiderFixture, fixture.slots().get(2)));
            String path = "/api/v1/bookings";

            var page = call(client, "GET", path + "?limit=1", customer.access());
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(JsonPath.<List<String>>read(page.body(), "$.items[*].bookingId"))
                .containsExactly(second.bookingId().toString());
            String cursor = JsonPath.read(page.body(), "$.nextCursor");
            var next = call(client, "GET", path + "?limit=1&cursor=" + cursor, customer.access());
            assertThat(next.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(next.body(), "$.items[*].bookingId"))
                .containsExactly(first.bookingId().toString());
            assertThat(JsonPath.<String>read(next.body(), "$.asOf")).isEqualTo(JsonPath.<String>read(page.body(), "$.asOf"));
            assertThat(call(client, "GET", path + "?cursor=" + cursor, outsider.access()).statusCode()).isEqualTo(400);
            assertThat(call(client, "GET", path + "?limit=101", customer.access()).statusCode()).isEqualTo(400);
            assertThat(call(client, "GET", path + "?cursor=invalid", customer.access()).statusCode()).isEqualTo(400);

            var detail = call(client, "GET", path + "/" + first.bookingId(), customer.access());
            assertThat(detail.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(detail.body(), "$.slotIds"))
                .containsExactly(fixture.slots().getFirst().toString());
            assertThat(JsonPath.<Integer>read(detail.body(), "$.totalPaise")).isEqualTo(1500);
            assertThat(detail.body()).doesNotContain("customerUserId", "createdBy", "quoteId", "requestHash",
                "cancellationPolicySnapshot", "pricingRevisionId");
            assertThat(call(client, "GET", path + "/" + another.bookingId(), customer.access()).statusCode()).isEqualTo(404);
            assertThat(call(client, "GET", path + "/" + first.bookingId(), null).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void partnerReservationsRequireActiveMembershipAndScopeDetailsToTheVenue() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var customer = registerAndLogin(client);
            var partner = registerAndLogin(client);
            replacePlatformRole(partner.userId(), "PARTNER");
            var fixture = bookingReadFixture(customer.userId());
            var other = bookingReadFixture(customer.userId());
            var own = reservations.reserve(customer.userId(), "owner-view-in-scope",
                reservationQuote(fixture, fixture.slots().getFirst()));
            var outside = reservations.reserve(customer.userId(), "owner-view-outside",
                reservationQuote(other, other.slots().getFirst()));
            UUID venue = jdbc.queryForObject("SELECT venue_id FROM catalog.courts WHERE id = ?", UUID.class, fixture.court());
            String path = "/api/v1/partner/venues/" + venue + "/reservations";

            assertThat(call(client, "GET", path, customer.access()).statusCode()).isEqualTo(403);
            assertThat(call(client, "GET", path, partner.access()).statusCode()).isEqualTo(404);
            jdbc.update("""
                INSERT INTO venue.venue_memberships (venue_id, user_id, venue_role, created_at, updated_at)
                VALUES (?, ?, 'OWNER', now(), now())
                """, venue, partner.userId());
            var page = call(client, "GET", path, partner.access());
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(page.body(), "$.items[*].bookingId"))
                .containsExactly(own.bookingId().toString());
            assertThat(call(client, "GET", path + "/" + own.bookingId(), partner.access()).statusCode()).isEqualTo(200);
            assertThat(call(client, "GET", path + "/" + outside.bookingId(), partner.access()).statusCode()).isEqualTo(404);

            jdbc.update("""
                UPDATE venue.venue_memberships
                   SET revoked_at = greatest(now(), updated_at),
                       updated_at = greatest(now(), updated_at)
                WHERE user_id = ? AND venue_id = ?
                """, partner.userId(), venue);
            assertThat(call(client, "GET", path + "/" + own.bookingId(), partner.access()).statusCode()).isEqualTo(404);
        }
    }

    private ReservationFixture bookingReadFixture(UUID actor) {
        var fixture = reservationFixture();
        return new ReservationFixture(actor, fixture.court(), fixture.sport(), fixture.slots());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void simultaneousUseOfOneKeyCommitsExactlyOneBooking(boolean samePayload) throws Exception {
        var fixture = reservationFixture();
        var firstQuote = reservationQuote(fixture, fixture.slots().getFirst());
        var secondQuote = samePayload ? firstQuote : reservationQuote(fixture, fixture.slots().get(1));
        String key = "simultaneous-reserve";
        var transaction = new TransactionTemplate(transactions);

        try (var workers = Executors.newFixedThreadPool(2)) {
            var attempts = transaction.execute(status -> {
                courtGates.lock(List.of(fixture.court()));
                var first = workers.submit(() -> reservations.reserve(fixture.actor(), key, firstQuote));
                awaitReservationWait("SELECT court_id FROM booking.court_inventory_gates%");
                var second = workers.submit(() -> attemptReservation(secondQuote, key));
                awaitReservationWait("INSERT INTO booking.idempotency_records%");
                return new ConcurrentReservationAttempts(first, second);
            });

            var firstHold = attempts.first().get(10, TimeUnit.SECONDS);
            var secondResult = attempts.second().get(10, TimeUnit.SECONDS);
            assertThat(secondResult).isEqualTo(samePayload ? firstHold : ReserveSlots.Failure.IDEMPOTENCY_MISMATCH);
            assertThat(reservations.reserve(fixture.actor(), key, firstQuote)).isEqualTo(firstHold);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.bookings WHERE court_id = ?",
            Integer.class, fixture.court())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.idempotency_records WHERE actor_id = ?",
            Integer.class, fixture.actor())).isEqualTo(1);
    }

    @Test
    void reservationKeysAreScopedToCustomerAndReceiptSurvivesConfirmation() {
        var fixture = reservationFixture();
        var quote = reservationQuote(fixture, fixture.slots().getFirst());
        String key = "customer-scope";
        var first = reservations.reserve(fixture.actor(), key, quote);
        UUID other = createUser(UUID.randomUUID() + "@example.test").id();
        assertThat(attemptReservation(quote, "another-key"))
            .isEqualTo(ReserveSlots.Failure.QUOTE_USED);
        assertThatThrownBy(() -> reservations.reserve(other, key, quote))
            .isInstanceOfSatisfying(ReserveSlots.Rejected.class, error ->
                assertThat(error.failure()).isEqualTo(ReserveSlots.Failure.INVALID_REQUEST));

        var otherFixture = new ReservationFixture(other, fixture.court(), fixture.sport(), fixture.slots());
        var second = reservations.reserve(other, key, reservationQuote(otherFixture, fixture.slots().get(1)));
        assertThat(second.bookingId()).isNotEqualTo(first.bookingId());

        new TransactionTemplate(transactions).executeWithoutResult(status -> confirmBookingHold(first.bookingId()));
        var expiredQuote = new ReserveSlots.Quote(quote.id(), quote.customerId(), quote.courtId(), quote.sportId(),
            Instant.EPOCH, quote.items(), quote.cancellationPolicySnapshot());
        assertThat(reservations.reserve(fixture.actor(), key, expiredQuote)).isEqualTo(first);
    }

    private void awaitReservationWait(String queryPattern) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        do {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            Boolean waiting = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM pg_stat_activity
                    WHERE wait_event_type = 'Lock' AND ltrim(query) LIKE ?
                )
                """, Boolean.class, queryPattern);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for reservation lock", interrupted);
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Reservation did not reach the expected lock");
    }

    private record ConcurrentReservationAttempts(java.util.concurrent.Future<ReserveSlots.Hold> first,
                                                 java.util.concurrent.Future<Object> second) {}

    @Test
    void concurrentOverlappingReservationsCommitExactlyOneWholeSelection() throws Exception {
        var fixture = reservationFixture();
        var first = reservationQuote(fixture, fixture.slots().get(1), fixture.slots().get(0));
        var second = reservationQuote(fixture, fixture.slots().get(2), fixture.slots().get(1));
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> reserveAfter(start, first));
            var b = workers.submit(() -> reserveAfter(start, second));
            start.countDown();
            assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                .anyMatch(ReserveSlots.Hold.class::isInstance)
                .anyMatch(ReserveSlots.Failure.SLOT_UNAVAILABLE::equals);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.bookings WHERE court_id = ?",
            Integer.class, fixture.court())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.booking_items WHERE court_id = ?",
            Integer.class, fixture.court())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.court_claims WHERE court_id = ?",
            Integer.class, fixture.court())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.idempotency_records WHERE actor_id = ?",
            Integer.class, fixture.actor())).isEqualTo(1);
    }

    @Test
    void blockedSlotRollsBackWholeSelectionAndAllowsSameKeyAfterRelease() {
        var fixture = reservationFixture();
        UUID covered = fixture.slots().get(1);
        UUID claim = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at)
            SELECT ?, court_id, 'MAINTENANCE', starts_at, ends_at FROM availability.slots WHERE id = ?
            """, claim, covered);
        var quote = reservationQuote(fixture, fixture.slots().get(0), covered);
        assertThatThrownBy(() -> reservations.reserve(fixture.actor(), "retry", quote))
            .isInstanceOfSatisfying(ReserveSlots.Rejected.class, error ->
                assertThat(error.failure()).isEqualTo(ReserveSlots.Failure.SLOT_UNAVAILABLE));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.bookings WHERE court_id = ?",
            Integer.class, fixture.court())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.booking_items WHERE court_id = ?",
            Integer.class, fixture.court())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking.idempotency_records WHERE actor_id = ?",
            Integer.class, fixture.actor())).isZero();

        jdbc.update("UPDATE booking.court_claims SET released_at = now() WHERE id = ?", claim);
        var hold = reservations.reserve(fixture.actor(), "retry", quote);
        assertThat(reservations.reserve(fixture.actor(), "retry", quote)).isEqualTo(hold);
        assertThat(jdbc.queryForList("""
            SELECT slot_id FROM booking.booking_items WHERE booking_id = ? ORDER BY item_no
            """, UUID.class, hold.bookingId())).containsExactly(fixture.slots().get(0), covered);
        var adjacent = reservationQuote(fixture, fixture.slots().get(2));
        assertThat(reservations.reserve(fixture.actor(), "adjacent", adjacent).bookingId())
            .isNotEqualTo(hold.bookingId());
    }

    @Test
    void checkoutReadsOnlyAnOwnedLiveHoldAndUsesConfiguredDuration() {
        var fixture = reservationFixture();
        var hold = reservations.reserve(fixture.actor(), "checkout",
            reservationQuote(fixture, fixture.slots().getFirst()));
        assertThat(activeHolds.find(fixture.actor(), hold.bookingId()))
            .isEqualTo(new FindActiveHold.ActiveHold(hold.bookingId(), 1500, "INR", hold.expiresAt()));
        assertThat(jdbc.queryForObject("""
            SELECT extract(epoch FROM expires_at - created_at)::integer
            FROM booking.slot_holds WHERE booking_id = ?
            """, Integer.class, hold.bookingId())).isEqualTo(600);
        UUID otherCustomer = createUser(UUID.randomUUID() + "@example.test").id();
        assertThatThrownBy(() -> activeHolds.find(otherCustomer, hold.bookingId()))
            .isInstanceOfSatisfying(FindActiveHold.Rejected.class, error ->
                assertThat(error.failure()).isEqualTo(FindActiveHold.Failure.NOT_FOUND));

        new TransactionTemplate(transactions).executeWithoutResult(transaction -> confirmBookingHold(hold.bookingId()));
        assertThatThrownBy(() -> activeHolds.find(fixture.actor(), hold.bookingId()))
            .isInstanceOfSatisfying(FindActiveHold.Rejected.class, error ->
                assertThat(error.failure()).isEqualTo(FindActiveHold.Failure.NOT_PAYABLE));
    }

    @Test
    void expiredHoldCannotBeConfirmedBeforeOrAfterItsReplacement() {
        var fixture = reservationFixture();
        UUID slot = fixture.slots().getFirst();
        var seeded = seedExpiredHold(fixture, slot);
        UUID expired = seeded.bookingId();
        assertThatThrownBy(() -> activeHolds.find(fixture.actor(), expired))
            .isInstanceOfSatisfying(FindActiveHold.Rejected.class, error ->
                assertThat(error.failure()).isEqualTo(FindActiveHold.Failure.EXPIRED));
        rejectedWith("23514", () -> new TransactionTemplate(transactions)
            .executeWithoutResult(transaction -> confirmBookingHold(expired)));
        assertThat(jdbc.queryForObject("SELECT kind FROM booking.court_claims WHERE id = ?", String.class, seeded.claimId()))
            .isEqualTo("HELD");
        var replacement = reservations.reserve(fixture.actor(), "replace", reservationQuote(fixture, slot));
        rejectedWith("23514", () -> jdbc.update("""
            UPDATE booking.bookings SET status = 'CONFIRMED', confirmed_at = now(), updated_at = now()
            WHERE id = ?
            """, expired));
        assertThat(jdbc.queryForObject("SELECT status FROM booking.bookings WHERE id = ?", String.class, expired))
            .isEqualTo("EXPIRED");
        assertThat(jdbc.queryForList("""
            SELECT booking_id FROM booking.court_claims WHERE court_id = ? AND released_at IS NULL
            """, UUID.class, fixture.court())).containsExactly(replacement.bookingId());
    }

    @Test
    void concurrentExpiryWorkersReleaseEachClaimOnceAndPreserveConfirmedBookings() throws Exception {
        var fixture = reservationFixture();
        var due = seedExpiredHold(fixture, fixture.slots().getFirst());
        var live = reservations.reserve(fixture.actor(), "live-to-confirm",
            reservationQuote(fixture, fixture.slots().get(1)));
        var transaction = new TransactionTemplate(transactions);

        try (var workers = Executors.newFixedThreadPool(2)) {
            transaction.executeWithoutResult(status -> {
                courtGates.lock(List.of(fixture.court()));
                confirmBookingHold(live.bookingId());
                try {
                    assertThat(workers.submit(holdExpiry::expireNext).get(10, TimeUnit.SECONDS)).isFalse();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
                    throw new AssertionError("Expiry worker should skip the court locked by confirmation", failure);
                }
            });

            var start = new CountDownLatch(1);
            java.util.concurrent.Callable<Boolean> expire = () -> {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Expiry workers did not start");
                }
                return holdExpiry.expireNext();
            };
            var first = workers.submit(expire);
            var second = workers.submit(expire);
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(true, false);
        }

        assertThat(holdExpiry.expireNext()).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM booking.bookings WHERE id = ?", String.class, due.bookingId()))
            .isEqualTo("EXPIRED");
        assertThat(jdbc.queryForList("""
            SELECT booking_id FROM booking.court_claims WHERE court_id = ? AND released_at IS NULL
            """, UUID.class, fixture.court())).containsExactly(live.bookingId());
        var replacement = reservations.reserve(fixture.actor(), "replace-expired",
            reservationQuote(fixture, fixture.slots().getFirst()));
        assertThat(activeHolds.find(fixture.actor(), replacement.bookingId()).bookingId())
            .isEqualTo(replacement.bookingId());
    }

    private SeededHold seedExpiredHold(ReservationFixture fixture, UUID slot) {
        UUID expired = UUID.randomUUID();
        UUID claim = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
            jdbc.update("""
                INSERT INTO booking.bookings (id, court_id, sport_id, customer_user_id, created_by, quote_id,
                    channel, status, starts_at, ends_at, total_paise, cancellation_policy_snapshot,
                    created_at, updated_at)
                SELECT ?, court_id, ?, ?, ?, ?, 'CUSTOMER', 'PENDING_PAYMENT', starts_at, ends_at, 1500,
                    '{"version":1}', now() - interval '10 minutes', now() - interval '10 minutes'
                FROM availability.slots WHERE id = ?
                """, expired, fixture.sport(), fixture.actor(), fixture.actor(), UUID.randomUUID(), slot);
            jdbc.update("""
                INSERT INTO booking.booking_items (booking_id, court_id, item_no, slot_id, starts_at, ends_at,
                    amount_paise)
                SELECT ?, court_id, 1, id, starts_at, ends_at, 1500 FROM availability.slots WHERE id = ?
                """, expired, slot);
            jdbc.update("""
                INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at, hold_expires_at,
                    booking_id, created_at)
                SELECT ?, court_id, 'HELD', starts_at, ends_at, now() - interval '5 minutes',
                    ?, now() - interval '10 minutes'
                FROM availability.slots WHERE id = ?
                """, claim, expired, slot);
            jdbc.update("""
                INSERT INTO booking.slot_holds (booking_id, claim_id, expires_at, created_at)
                VALUES (?, ?, now() - interval '5 minutes', now() - interval '10 minutes')
                """, expired, claim);
        });

        return new SeededHold(expired, claim);
    }

    private record SeededHold(UUID bookingId, UUID claimId) {}

    private void confirmBookingHold(UUID bookingId) {
        jdbc.update("""
            UPDATE booking.court_claims SET kind = 'BOOKED', hold_expires_at = NULL
            WHERE booking_id = ?
            """, bookingId);
        jdbc.update("""
            UPDATE booking.bookings SET status = 'CONFIRMED', confirmed_at = now(), updated_at = now()
            WHERE id = ?
            """, bookingId);
    }

    private Object reserveAfter(CountDownLatch start, ReserveSlots.Quote quote) throws InterruptedException {
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new AssertionError("Reservation race did not start");
        }
        return attemptReservation(quote, quote.id().toString());
    }

    private Object attemptReservation(ReserveSlots.Quote quote, String key) {
        try {
            return reservations.reserve(quote.customerId(), key, quote);
        } catch (ReserveSlots.Rejected error) {
            return error.failure();
        }
    }

    private ReservationFixture reservationFixture() {
        UUID actor = createUser(UUID.randomUUID() + "@example.test").id();
        UUID sport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID venue = UUID.randomUUID();
        UUID court = addSearchVenue(venue, 70, "PUBLISHED", "ACTIVE", sport, true);
        var zone = ZoneId.of("Asia/Kolkata");
        var date = LocalDate.now(zone).plusDays(3);
        jdbc.update("UPDATE catalog.venues SET time_zone = ? WHERE id = ?", zone.getId(), venue);
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO catalog.venue_schedules (id, venue_id, revision, effective_from, time_zone)
            VALUES (?, ?, 1, ?, 'Asia/Kolkata')
            """, schedule, venue, date.minusDays(1));
        jdbc.update("""
            INSERT INTO catalog.schedule_windows (schedule_id, iso_weekday, opens_minute, closes_minute)
            VALUES (?, ?, 540, 720)
            """, schedule, date.getDayOfWeek().getValue());
        assertThat(generator.generate(court, date).activated()).isEqualTo(3);
        return new ReservationFixture(actor, court, sport, generatedSlotIds(court));
    }

    private ReserveSlots.Quote reservationQuote(ReservationFixture fixture, UUID... slotIds) {
        return new ReserveSlots.Quote(UUID.randomUUID(), fixture.actor(), fixture.court(), fixture.sport(),
            Instant.now().plusSeconds(300), java.util.Arrays.stream(slotIds)
                .map(id -> new ReserveSlots.Item(id, 1500, null)).toList(), "{\"version\":1}");
    }

    private record ReservationFixture(UUID actor, UUID court, UUID sport, List<UUID> slots) {}

    @Test
    @Transactional
    void bookingSchemaAcceptsAtomicConfirmationAndRejectsDuplicateReceipt() {
        var data = bookingFixture();
        insertBooking(data, data.actor(), 3000);
        insertBookingItem(data, data.firstSlot(), 1, 1500);
        insertBookingItem(data, data.secondSlot(), 2, 1500);
        insertBookingClaim(data, true);
        reserveBookingReceipt(data);
        jdbc.update("""
            UPDATE booking.idempotency_records
            SET booking_id = ?, response_status = 201, response_body = jsonb_build_object('bookingId', ?::text)
            WHERE actor_id = ? AND operation_key = 'reserve-1'
            """, data.booking(), data.booking(), data.actor());
        jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
        jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
        jdbc.update("""
            UPDATE booking.court_claims SET kind = 'BOOKED', hold_expires_at = NULL WHERE booking_id = ?
            """, data.booking());
        jdbc.update("""
            UPDATE booking.bookings SET status = 'CONFIRMED', confirmed_at = now(), updated_at = now() WHERE id = ?
            """, data.booking());
        jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");
        assertThat(jdbc.queryForObject("SELECT status FROM booking.bookings WHERE id = ?", String.class, data.booking()))
            .isEqualTo("CONFIRMED");
        rejectedWith("23505", () -> reserveBookingReceipt(data));
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing-item", "wrong-total", "missing-claim", "missing-hold", "gap", "incomplete-receipt"})
    @Transactional
    void bookingSchemaRejectsIncompleteAggregates(String defect) {
        var data = bookingFixture();
        insertBooking(data, data.actor(), "wrong-total".equals(defect) ? 3100 : 3000);
        insertBookingItem(data, data.firstSlot(), 1, 1500);
        if (!"missing-item".equals(defect)) {
            insertBookingItem(data, data.secondSlot(), "gap".equals(defect) ? 3 : 2, 1500);
        }
        if (!"missing-claim".equals(defect)) {
            insertBookingClaim(data, !"missing-hold".equals(defect));
        }
        if ("incomplete-receipt".equals(defect)) {
            reserveBookingReceipt(data);
        }
        rejectedWith("23514", () -> jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"foreign-customer", "duplicate-quote", "cross-court-item", "mutable-item", "mutable-total"})
    @Transactional
    void bookingSchemaPreservesOwnershipAndSnapshots(String defect) {
        var data = bookingFixture();
        if ("foreign-customer".equals(defect)) {
            UUID another = createUser(UUID.randomUUID() + "@example.test").id();
            rejectedWith("23514", () -> insertBooking(data, another, 3000));
            return;
        }
        insertBooking(data, data.actor(), 3000);
        switch (defect) {
            case "duplicate-quote" -> {
                var duplicate = new BookingFixture(data.actor(), data.court(), data.sport(), UUID.randomUUID(),
                    data.quote(), data.firstSlot(), data.secondSlot());
                rejectedWith("23505", () -> insertBooking(duplicate, data.actor(), 3000));
            }
            case "cross-court-item" -> {
                UUID otherCourt = createSlotCourt(createVenue());
                UUID otherSlot = insertSlot(otherCourt, "2030-01-01T10:00:00Z", "2030-01-01T11:00:00Z", null);
                rejectedWith("23503", () -> insertBookingItem(data, otherSlot, 1, 1500));
            }
            case "mutable-item" -> {
                insertBookingItem(data, data.firstSlot(), 1, 1500);
                rejectedWith("23514", () -> jdbc.update("""
                    UPDATE booking.booking_items SET amount_paise = 42 WHERE booking_id = ?
                    """, data.booking()));
            }
            case "mutable-total" -> rejectedWith("23514", () -> jdbc.update("""
                UPDATE booking.bookings SET total_paise = 42 WHERE id = ?
                """, data.booking()));
            default -> throw new AssertionError(defect);
        }
    }

    private BookingFixture bookingFixture() {
        UUID actor = createUser(UUID.randomUUID() + "@example.test").id();
        UUID sport = jdbc.queryForObject("SELECT id FROM catalog.sports WHERE code = 'tennis'", UUID.class);
        UUID court = addSearchVenue(UUID.randomUUID(), 70, "DRAFT", "ACTIVE", sport, true);
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", court);
        UUID first = insertSlot(court, "2030-01-01T10:00:00Z", "2030-01-01T11:00:00Z", null);
        UUID second = insertSlot(court, "2030-01-01T11:00:00Z", "2030-01-01T12:00:00Z", null);
        return new BookingFixture(actor, court, sport, UUID.randomUUID(), UUID.randomUUID(), first, second);
    }

    private void insertBooking(BookingFixture data, UUID customer, long total) {
        jdbc.update("""
            INSERT INTO booking.bookings (id, court_id, sport_id, customer_user_id, created_by, quote_id, channel,
                status, starts_at, ends_at, total_paise, cancellation_policy_snapshot)
            VALUES (?, ?, ?, ?, ?, ?, 'CUSTOMER', 'PENDING_PAYMENT', '2030-01-01T10:00:00Z',
                '2030-01-01T12:00:00Z', ?, '{"version":1}')
            """, data.booking(), data.court(), data.sport(), customer, data.actor(), data.quote(), total);
    }

    private void insertBookingItem(BookingFixture data, UUID slot, int item, long price) {
        jdbc.update("""
            INSERT INTO booking.booking_items (booking_id, court_id, item_no, slot_id, starts_at, ends_at, amount_paise)
            SELECT ?, ?, ?, id, starts_at, ends_at, ? FROM availability.slots WHERE id = ?
            """, data.booking(), data.court(), item, price, slot);
    }

    private void insertBookingClaim(BookingFixture data, boolean includeHold) {
        UUID claim = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO booking.court_claims (id, court_id, kind, starts_at, ends_at, hold_expires_at, booking_id)
            VALUES (?, ?, 'HELD', '2030-01-01T10:00:00Z', '2030-01-01T12:00:00Z', '2030-01-01T09:05:00Z', ?)
            """, claim, data.court(), data.booking());
        if (includeHold) {
            jdbc.update("""
                INSERT INTO booking.slot_holds (booking_id, claim_id, expires_at, created_at)
                VALUES (?, ?, '2030-01-01T09:05:00Z', '2030-01-01T09:00:00Z')
                """, data.booking(), claim);
        }
    }

    private void reserveBookingReceipt(BookingFixture data) {
        jdbc.update("""
            INSERT INTO booking.idempotency_records (actor_id, operation, target_id, operation_key, request_hash)
            VALUES (?, 'RESERVE', ?, 'reserve-1', ?)
            """, data.actor(), new UUID(0, 0), new byte[32]);
    }

    private record BookingFixture(UUID actor, UUID court, UUID sport, UUID booking, UUID quote,
                                  UUID firstSlot, UUID secondSlot) {}

    private UUID createSlotCourt(UUID venue) {
        UUID court = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO catalog.courts (id, venue_id, name, status, created_at, updated_at)
            VALUES (?, ?, 'Slot Test Court', 'ACTIVE', now(), now())
            """, court, venue);
        return court;
    }

    private UUID insertSlot(UUID court, String start, String end, Long price) {
        UUID slot = UUID.randomUUID();
        assertThat(jdbc.update("""
            INSERT INTO availability.slots (id, court_id, starts_at, ends_at, price_paise)
            VALUES (?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), ?)
            """, slot, court, start, end, price)).isEqualTo(1);
        return slot;
    }

    private RefreshSessionEntity createSession(UUID userId) {
        return sessions.saveAndFlush(new RefreshSessionEntity(UUID.randomUUID(), userId,
            NOW, NOW.plusSeconds(600), NOW.plusSeconds(1800)));
    }

    private RefreshTokenEntity createToken(UUID sessionId, int marker, UUID predecessorId) {
        return tokens.saveAndFlush(new RefreshTokenEntity(UUID.randomUUID(), sessionId, digest(marker),
            NOW.plusSeconds(10), NOW.plusSeconds(600), predecessorId));
    }

    private static byte[] digest(int marker) {
        byte[] value = new byte[32];
        value[0] = (byte) marker;
        return value;
    }

    private static void rejectedWith(String sqlState, Runnable attempt) {
        assertThatThrownBy(attempt::run).isInstanceOf(DataIntegrityViolationException.class)
            .satisfies(exception -> assertThat(NestedExceptionUtils.getMostSpecificCause(exception))
                .isInstanceOfSatisfying(SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo(sqlState)));
    }

    private static String requiredEnvironmentVariable(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + name + " for the migration verification profile.");
        }
        return value;
    }
}
