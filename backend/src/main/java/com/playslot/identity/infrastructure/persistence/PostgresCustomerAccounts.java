package com.playslot.identity.infrastructure.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.playslot.identity.application.port.out.CustomerAccounts;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresCustomerAccounts implements CustomerAccounts {

    private final JdbcTemplate jdbc;

    PostgresCustomerAccounts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean create(UUID id, String normalizedEmail, String passwordHash, Instant now) {
        OffsetDateTime timestamp = now.atOffset(ZoneOffset.UTC);
        // The role grant runs only for the winning insert, within the same atomic statement.
        return jdbc.update("""
            WITH created_user AS (
                INSERT INTO identity.users (id, email_normalized, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                ON CONFLICT ON CONSTRAINT users_email_unique DO NOTHING
                RETURNING id, created_at
            ), granted_customer AS (
                INSERT INTO identity.user_roles (user_id, role_code, created_at, updated_at)
                SELECT id, 'CUSTOMER', created_at, created_at FROM created_user
                RETURNING user_id
            )
            INSERT INTO notification.customer_deliveries (source_id, recipient_id, template)
            SELECT user_id, user_id, 'REGISTRATION' FROM granted_customer
            """, id, normalizedEmail, passwordHash, timestamp, timestamp) == 1;
    }
}
