package com.playslot.identity.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "user_roles", schema = "identity")
public class UserRoleEntity {

    @EmbeddedId
    private UserRoleId id;

    @Column(name = "granted_by")
    private UUID grantedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected UserRoleEntity() {}

    public UserRoleEntity(UserRoleId id, UUID grantedBy, Instant now) {
        this.id = id;
        this.grantedBy = grantedBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UserRoleId id() { return id; }

    public void revoke(Instant now) {
        revokedAt = now;
        updatedAt = now;
    }
}
