package com.playslot.identity.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "refresh_sessions", schema = "identity")
public class RefreshSessionEntity {

    public enum RevocationReason { LOGOUT, REPLAY, ACCOUNT_DISABLED, CREDENTIAL_RESET, ADMINISTRATIVE }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "issued_at", nullable = false)
    private Instant issuedAt;

    @Column(name = "idle_expires_at", nullable = false)
    private Instant idleExpiresAt;

    @Column(name = "absolute_expires_at", nullable = false)
    private Instant absoluteExpiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "revocation_reason", length = 32)
    private RevocationReason revocationReason;

    protected RefreshSessionEntity() {}

    public RefreshSessionEntity(UUID id, UUID userId, Instant issuedAt, Instant idleExpiresAt, Instant absoluteExpiresAt) {
        this.id = id;
        this.userId = userId;
        this.issuedAt = issuedAt;
        this.idleExpiresAt = idleExpiresAt;
        this.absoluteExpiresAt = absoluteExpiresAt;
    }

    public UUID id() { return id; }
    public UUID userId() { return userId; }
    public Instant idleExpiresAt() { return idleExpiresAt; }
    public Instant absoluteExpiresAt() { return absoluteExpiresAt; }

    public boolean isActiveAt(Instant now) {
        return revokedAt == null && idleExpiresAt.isAfter(now) && absoluteExpiresAt.isAfter(now);
    }

    public void advanceIdleExpiry(Instant expiry) {
        idleExpiresAt = expiry;
    }

    public void revoke(Instant now, RevocationReason reason) {
        revokedAt = now;
        revocationReason = reason;
    }
}
