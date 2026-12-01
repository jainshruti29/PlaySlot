package com.playslot;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class FlywayMigrationIT {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final String FIXTURE_HASH = "test-encoded-credential-fixture";

    @DynamicPropertySource
    static void configureCleanDatabase(DynamicPropertyRegistry properties) throws SQLException {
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

    @Autowired private EntityManager entityManager;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private UserRoleRepository grants;
    @Autowired private RefreshSessionRepository sessions;
    @Autowired private RefreshTokenRepository tokens;

    @Test
    void appliesMigrationsAndEnablesExtensionsOnCleanPostgresql() {
        assertThat(jdbc.queryForList("""
            SELECT version FROM flyway.flyway_schema_history
            WHERE success AND version IS NOT NULL ORDER BY installed_rank
            """, String.class)).startsWith("1", "2", "3");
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
