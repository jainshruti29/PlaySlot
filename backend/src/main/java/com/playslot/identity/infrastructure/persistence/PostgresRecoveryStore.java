package com.playslot.identity.infrastructure.persistence;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.playslot.identity.application.port.in.AccountRecovery.Purpose;
import com.playslot.identity.application.port.out.RecoveryStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresRecoveryStore implements RecoveryStore {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final Clock clock;

    PostgresRecoveryStore(JdbcTemplate jdbc, UserRepository users, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.clock = clock;
    }

    @Override
    public boolean allow(byte[] bucket, int limit) {
        var now = now();
        var window = now.truncatedTo(ChronoUnit.HOURS).plusMinutes(now.getMinute() / 15 * 15L);
        return jdbc.update("""
            INSERT INTO identity.challenge_limits AS limits (bucket, window_started, attempts)
            VALUES (?, ?, 1)
            ON CONFLICT (bucket) DO UPDATE SET
                attempts = CASE WHEN limits.window_started < excluded.window_started THEN 1 ELSE limits.attempts + 1 END,
                window_started = excluded.window_started
            WHERE limits.window_started < excluded.window_started
                OR (limits.window_started = excluded.window_started AND limits.attempts < ?)
            """, bucket, window, limit) == 1;
    }

    @Override
    @Transactional
    public boolean issue(Purpose purpose, String email, byte[] digest, Duration lifetime) {
        var candidates = jdbc.query("SELECT id FROM identity.users WHERE email_normalized = ?",
            (row, index) -> row.getObject(1, UUID.class), email);
        if (candidates.isEmpty()) {
            return false;
        }
        // A scalar lookup avoids loading stale account state before waiting for the account lock.
        return issueForAccount(candidates.getFirst(), purpose, digest, lifetime);
    }

    private boolean issueForAccount(UUID userId, Purpose purpose, byte[] digest, Duration lifetime) {
        if (!lockActive(userId)) {
            return false;
        }
        if (purpose == Purpose.VERIFY_EMAIL && Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT email_verified_at IS NOT NULL FROM identity.users WHERE id = ?", Boolean.class, userId))) {
            return false;
        }
        var now = now();
        jdbc.update("UPDATE identity.account_challenges SET spent_at = ? WHERE user_id = ? AND purpose = ? AND spent_at IS NULL",
            now, userId, purpose.name());
        jdbc.update("INSERT INTO identity.account_challenges (digest, user_id, purpose, issued_at, expires_at) VALUES (?, ?, ?, ?, ?)",
            digest, userId, purpose.name(), now, now.plus(lifetime));
        return true;
    }

    @Override
    @Transactional
    public boolean consume(Purpose purpose, byte[] digest, String passwordHash) {
        var candidates = jdbc.query("""
            SELECT user_id FROM identity.account_challenges WHERE digest = ? AND purpose = ?
            """, (row, index) -> row.getObject(1, UUID.class), digest, purpose.name());
        if (candidates.isEmpty() || !lockActive(candidates.getFirst())) {
            return false;
        }
        UUID userId = candidates.getFirst();
        var now = now();
        int consumed = jdbc.update("""
            UPDATE identity.account_challenges SET spent_at = ?
            WHERE digest = ? AND purpose = ? AND spent_at IS NULL AND expires_at > ?
            """, now, digest, purpose.name(), now);
        if (consumed == 0) {
            return false;
        }
        if (purpose == Purpose.VERIFY_EMAIL) {
            jdbc.update("UPDATE identity.users SET email_verified_at = ?, updated_at = ? WHERE id = ?", now, now, userId);
        } else {
            jdbc.update("UPDATE identity.users SET password_hash = ?, updated_at = ? WHERE id = ?", passwordHash, now, userId);
            jdbc.update("""
                UPDATE identity.refresh_sessions SET revoked_at = ?, revocation_reason = 'CREDENTIAL_RESET'
                WHERE user_id = ? AND revoked_at IS NULL
                """, now, userId);
        }
        return true;
    }

    private boolean lockActive(UUID id) {
        return users.lockById(id).filter(user -> user.status() == UserEntity.Status.ACTIVE).isPresent();
    }

    private OffsetDateTime now() {
        return clock.instant().atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }
}
