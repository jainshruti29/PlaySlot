package com.playslot.catalog.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "amenities", schema = "catalog")
public class AmenityEntity {

    @Id
    @Column(length = 32)
    private String code;
    @Column(nullable = false)
    private boolean active;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AmenityEntity() {}

    public AmenityEntity(String code, Instant now) {
        this.code = code;
        active = true;
        createdAt = now;
        updatedAt = now;
    }
}
