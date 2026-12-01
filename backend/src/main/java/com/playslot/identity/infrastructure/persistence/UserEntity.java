package com.playslot.identity.infrastructure.persistence;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "users", schema = "identity")
public class UserEntity {

    public enum Status { ACTIVE, DISABLED }

    @Id
    private UUID id;

    @Column(name = "email_normalized", nullable = false, length = 254)
    private String emailNormalized;

    @Column(name = "password_hash", nullable = false, columnDefinition = "text")
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserEntity() {}

    public UserEntity(UUID id, String email, String passwordHash, Status status, Instant now) {
        this.id = id;
        this.emailNormalized = normalizeEmail(email);
        this.passwordHash = passwordHash;
        this.status = status;
        this.createdAt = now;
        this.updatedAt = now;
    }

    static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public UUID id() { return id; }
    public String emailNormalized() { return emailNormalized; }
    public String passwordHash() { return passwordHash; }
    public Status status() { return status; }
    public Instant createdAt() { return createdAt; }
}
