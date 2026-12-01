package com.playslot.identity.infrastructure.persistence;

import java.util.UUID;

import com.playslot.identity.application.port.in.GrantPartnerRole;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresPartnerRoleGrant implements GrantPartnerRole {
    private final JdbcTemplate jdbc;
    private final UserRepository users;

    PostgresPartnerRoleGrant(JdbcTemplate jdbc, UserRepository users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #reviewer)")
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean grant(UUID applicant, UUID reviewer) {
        if (applicant.equals(reviewer) || users.lockById(applicant)
            .filter(user -> user.status() == UserEntity.Status.ACTIVE).isEmpty()) {
            return false;
        }
        jdbc.update("""
            INSERT INTO identity.user_roles (user_id, role_code, granted_by, created_at, updated_at)
            VALUES (?, 'PARTNER', ?, now(), now())
            ON CONFLICT (user_id, role_code) DO UPDATE SET
                granted_by = excluded.granted_by, revoked_at = NULL, updated_at = greatest(user_roles.updated_at, now())
            WHERE user_roles.revoked_at IS NOT NULL
            """, applicant, reviewer);
        return true;
    }
}
