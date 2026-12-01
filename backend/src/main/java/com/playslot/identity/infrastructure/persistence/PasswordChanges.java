package com.playslot.identity.infrastructure.persistence;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/** Called within a transaction that holds the user lock. */
final class PasswordChanges {

    private PasswordChanges() {}

    static void apply(JdbcTemplate jdbc, UUID userId, String passwordHash, OffsetDateTime now) {
        jdbc.update("UPDATE identity.users SET password_hash = ?, updated_at = greatest(updated_at, ?) WHERE id = ?",
            passwordHash, now, userId);
        jdbc.update("""
            UPDATE identity.refresh_sessions SET revoked_at = greatest(issued_at, ?), revocation_reason = 'CREDENTIAL_RESET'
            WHERE user_id = ? AND revoked_at IS NULL
            """, now, userId);
        jdbc.update("""
            UPDATE identity.account_challenges SET spent_at = greatest(issued_at, ?)
            WHERE user_id = ? AND purpose = 'RESET_PASSWORD' AND spent_at IS NULL
            """, now, userId);
    }
}
