package com.playslot.identity.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "refresh_tokens", schema = "identity")
public class RefreshTokenEntity {

    @Id
    private UUID id;

    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    @Column(name = "credential_digest", nullable = false, columnDefinition = "bytea")
    private byte[] credentialDigest;

    @Column(name = "issued_at", nullable = false)
    private Instant issuedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "predecessor_id")
    private UUID predecessorId;

    protected RefreshTokenEntity() {}

    public RefreshTokenEntity(UUID id, UUID sessionId, byte[] credentialDigest,
                              Instant issuedAt, Instant expiresAt, UUID predecessorId) {
        this.id = id;
        this.sessionId = sessionId;
        this.credentialDigest = credentialDigest.clone();
        this.issuedAt = issuedAt;
        this.expiresAt = expiresAt;
        this.predecessorId = predecessorId;
    }

    public UUID id() { return id; }
    public UUID sessionId() { return sessionId; }
    public Instant consumedAt() { return consumedAt; }
    public Instant expiresAt() { return expiresAt; }
    public UUID predecessorId() { return predecessorId; }

    public void recordConsumption(Instant now) {
        consumedAt = now;
    }
}
