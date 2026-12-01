package com.playslot.catalog.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "venue_sports", schema = "catalog")
public class VenueSportEntity {

    @EmbeddedId
    private Key id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected VenueSportEntity() {}

    public VenueSportEntity(UUID venueId, UUID sportId, Instant now) {
        id = new Key(venueId, sportId);
        createdAt = now;
    }

    @Embeddable
    public record Key(@Column(name = "venue_id") UUID venueId,
                      @Column(name = "sport_id") UUID sportId) {}
}
