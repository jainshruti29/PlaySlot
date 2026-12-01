package com.playslot.catalog.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "venue_media", schema = "catalog")
public class VenueMediaEntity {

    public enum Status { PENDING, READY, REJECTED }

    @Id
    private UUID id;
    @Column(name = "venue_id", nullable = false)
    private UUID venueId;
    @Column(name = "storage_key", nullable = false, length = 512)
    private String storageKey;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;
    @Column(name = "alt_text", nullable = false, length = 160)
    private String altText;
    private Integer position;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected VenueMediaEntity() {}

    public VenueMediaEntity(UUID id, UUID venueId, String storageKey, Status status, String altText, Integer position,
                            Instant now) {
        this.id = id;
        this.venueId = venueId;
        this.storageKey = storageKey;
        this.status = status;
        this.altText = altText;
        this.position = position;
        createdAt = now;
        updatedAt = now;
    }

    public Status status() { return status; }
    public Integer position() { return position; }
}
