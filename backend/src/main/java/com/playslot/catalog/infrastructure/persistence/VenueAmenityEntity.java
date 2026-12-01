package com.playslot.catalog.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "venue_amenities", schema = "catalog")
public class VenueAmenityEntity {

    @EmbeddedId
    private Key id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected VenueAmenityEntity() {}

    public VenueAmenityEntity(UUID venueId, String amenityCode, Instant now) {
        id = new Key(venueId, amenityCode);
        createdAt = now;
    }

    @Embeddable
    public record Key(@Column(name = "venue_id") UUID venueId,
                      @Column(name = "amenity_code", length = 32) String amenityCode) {}
}
