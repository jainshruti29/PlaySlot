package com.playslot.identity.infrastructure.persistence;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.playslot.identity.application.port.out.AuthenticationSessions.Account;
import com.playslot.identity.application.port.out.ProfileStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresProfileStore implements ProfileStore {

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final Clock clock;

    PostgresProfileStore(JdbcTemplate jdbc, UserRepository users, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.clock = clock;
    }

    @Override
    public Optional<Details> read(UUID id) {
        return jdbc.query("""
            SELECT display_name, email_normalized, email_verified_at IS NOT NULL FROM identity.users
            WHERE id = ? AND status = 'ACTIVE'
            """, (row, index) -> new Details(row.getString(1), row.getString(2), row.getBoolean(3)), id).stream().findFirst();
    }

    @Override
    public boolean rename(UUID id, String displayName) {
        return jdbc.update("""
            UPDATE identity.users SET display_name = ?, updated_at = greatest(updated_at, ?)
            WHERE id = ? AND status = 'ACTIVE'
            """, displayName, clock.instant().atOffset(ZoneOffset.UTC), id) == 1;
    }

    @Override
    public Optional<Account> credential(UUID id) {
        return users.findById(id)
            .map(user -> new Account(user.id(), user.passwordHash(), user.status() == UserEntity.Status.ACTIVE));
    }

    @Override
    @Transactional
    public boolean changePassword(Account verified, String passwordHash) {
        var locked = users.lockById(verified.id());
        if (locked.isEmpty() || locked.get().status() != UserEntity.Status.ACTIVE
            || !locked.get().passwordHash().equals(verified.passwordHash())) {
            return false;
        }
        PasswordChanges.apply(jdbc, verified.id(), passwordHash, clock.instant().atOffset(ZoneOffset.UTC));
        return true;
    }
}
