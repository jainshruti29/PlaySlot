package com.playslot.venue.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "venue_memberships", schema = "venue")
public class VenueMembershipEntity {

    public enum Role { OWNER, MANAGER, OPERATOR }

    @EmbeddedId
    private Key id;
    @Enumerated(EnumType.STRING)
    @Column(name = "venue_role", nullable = false, length = 16)
    private Role role;
    @Column(name = "granted_by")
    private UUID grantedBy;
    @Column(name = "revoked_at")
    private Instant revokedAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected VenueMembershipEntity() {}

    public VenueMembershipEntity(UUID venueId, UUID userId, Role role, UUID grantedBy, Instant now) {
        id = new Key(venueId, userId);
        this.role = role;
        this.grantedBy = grantedBy;
        createdAt = now;
        updatedAt = now;
    }

    public Role role() { return role; }

    @Embeddable
    public record Key(@Column(name = "venue_id") UUID venueId,
                      @Column(name = "user_id") UUID userId) {}
}
