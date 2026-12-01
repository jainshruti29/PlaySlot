package com.playslot.identity.infrastructure.persistence;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.identity.application.port.out.AuthenticationSessions;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresAuthenticationSessions implements AuthenticationSessions {

    private static final Duration IDLE_LIFETIME = Duration.ofDays(7);
    private static final Duration ABSOLUTE_LIFETIME = Duration.ofDays(30);

    private final UserRepository users;
    private final RefreshSessionRepository sessions;
    private final RefreshTokenRepository tokens;
    private final EntityManager entities;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    PostgresAuthenticationSessions(UserRepository users, RefreshSessionRepository sessions,
                                   RefreshTokenRepository tokens, EntityManager entities,
                                   JdbcTemplate jdbc, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.tokens = tokens;
        this.entities = entities;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Optional<Account> findAccount(String email) {
        return users.findByEmailNormalized(email)
            .map(user -> new Account(user.id(), user.passwordHash(), user.status() == UserEntity.Status.ACTIVE));
    }

    @Override
    @Transactional
    public Optional<Session> open(Account verified, byte[] digest) {
        var user = users.lockById(verified.id()).orElse(null);
        if (!active(user) || !user.passwordHash().equals(verified.passwordHash())) {
            return Optional.empty();
        }
        Instant now = now();
        UUID sessionId = UUID.randomUUID();
        Instant idleExpiry = now.plus(IDLE_LIFETIME);
        entities.persist(new RefreshSessionEntity(sessionId, user.id(), now, idleExpiry, now.plus(ABSOLUTE_LIFETIME)));
        entities.persist(new RefreshTokenEntity(UUID.randomUUID(), sessionId, digest, now, idleExpiry, null));
        return Optional.of(new Session(sessionId, user.id(), now));
    }

    @Override
    @Transactional
    public Optional<Session> rotate(byte[] currentDigest, byte[] nextDigest) {
        var locked = lockFamily(currentDigest).orElse(null);
        Instant now = now();
        if (locked == null || !active(locked.user()) || !locked.session().isActiveAt(now)) {
            return Optional.empty();
        }

        var session = locked.session();
        var token = tokens.findByCredentialDigest(currentDigest).orElseThrow();
        if (token.consumedAt() != null) {
            session.revoke(now, RefreshSessionEntity.RevocationReason.REPLAY);
            return Optional.empty();
        }
        if (!token.expiresAt().isAfter(now)) {
            return Optional.empty();
        }

        Instant idleExpiry = now.plus(IDLE_LIFETIME);
        if (idleExpiry.isAfter(session.absoluteExpiresAt())) {
            idleExpiry = session.absoluteExpiresAt();
        }
        session.advanceIdleExpiry(idleExpiry);
        token.recordConsumption(now);
        // Hibernate queues inserts before updates. Release the partial unique index entry first.
        entities.flush();
        entities.persist(new RefreshTokenEntity(UUID.randomUUID(), session.id(), nextDigest, now, idleExpiry, token.id()));
        return Optional.of(new Session(session.id(), session.userId(), now));
    }

    @Override
    @Transactional
    public void revoke(byte[] digest) {
        lockFamily(digest).ifPresent(locked -> {
            Instant now = now();
            if (locked.session().isActiveAt(now)) {
                locked.session().revoke(now, RefreshSessionEntity.RevocationReason.LOGOUT);
            }
        });
    }

    @Override
    public Optional<List<String>> activeRoles(UUID userId, UUID sessionId, Instant now) {
        var timestamp = now.atOffset(ZoneOffset.UTC);
        var roles = jdbc.query("""
            SELECT grants.role_code
            FROM identity.refresh_sessions session
            JOIN identity.users account ON account.id = session.user_id
            LEFT JOIN identity.user_roles grants ON grants.user_id = account.id AND grants.revoked_at IS NULL
            WHERE session.id = ? AND account.id = ? AND account.status = 'ACTIVE' AND session.revoked_at IS NULL
                AND session.idle_expires_at > ? AND session.absolute_expires_at > ?
            """, (row, index) -> Optional.ofNullable(row.getString(1)), sessionId, userId, timestamp, timestamp);
        return roles.isEmpty() ? Optional.empty() : Optional.of(roles.stream().flatMap(Optional::stream).toList());
    }

    private Optional<LockedFamily> lockFamily(byte[] digest) {
        // Resolve scalar IDs first so a waiter loads entity state only after the locks are acquired.
        return sessions.findFamilyByDigest(digest).flatMap(family ->
            users.lockById(family.getUserId()).flatMap(user ->
                sessions.lockById(family.getSessionId()).map(session -> new LockedFamily(user, session))));
    }

    private static boolean active(UserEntity user) {
        return user != null && user.status() == UserEntity.Status.ACTIVE;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private record LockedFamily(UserEntity user, RefreshSessionEntity session) {}
}
