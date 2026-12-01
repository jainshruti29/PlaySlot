package com.playslot.catalog.infrastructure.persistence;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;

@Entity
@Table(name = "venues", schema = "catalog")
public class VenueEntity {

    public enum Publication { DRAFT, PUBLISHED, WITHDRAWN }
    public enum Approval { NOT_SUBMITTED, IN_REVIEW, APPROVED, CHANGES_REQUESTED, SUSPENDED }

    private static final GeometryFactory WGS84 = new GeometryFactory(new PrecisionModel(), 4326);

    @Id
    private UUID id;
    @Column(nullable = false, length = 120)
    private String name;
    @Embedded
    private Address address;

    @JdbcTypeCode(SqlTypes.GEOGRAPHY)
    @Column(nullable = false, columnDefinition = "geography(Point,4326)")
    private Point location;

    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone;
    @Enumerated(EnumType.STRING)
    @Column(name = "publication_state", nullable = false, length = 16)
    private Publication publicationState;
    @Enumerated(EnumType.STRING)
    @Column(name = "approval_state", nullable = false, length = 24)
    private Approval approvalState;
    @Column(name = "submitted_version")
    private Long submittedVersion;
    @Version
    private long version;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected VenueEntity() {}

    public VenueEntity(UUID id, String name, Address address, double latitude, double longitude, ZoneId timeZone,
                       Instant now) {
        if (!Double.isFinite(latitude) || Math.abs(latitude) > 90
            || !Double.isFinite(longitude) || Math.abs(longitude) > 180) {
            throw new IllegalArgumentException("Invalid venue coordinates.");
        }
        this.id = id;
        this.name = name;
        this.address = address;
        this.location = WGS84.createPoint(new Coordinate(longitude, latitude));
        this.timeZone = timeZone.getId();
        this.publicationState = Publication.DRAFT;
        this.approvalState = Approval.NOT_SUBMITTED;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Address address() { return address; }
    public double latitude() { return location.getY(); }
    public double longitude() { return location.getX(); }
    public String timeZone() { return timeZone; }

    @Embeddable
    public record Address(
        @Column(name = "address_line_1", nullable = false, length = 120) String line1,
        @Column(name = "address_line_2", length = 120) String line2,
        @Column(nullable = false, length = 80) String locality,
        @Column(nullable = false, length = 80) String region,
        @Column(name = "postal_code", nullable = false, length = 20) String postalCode,
        @Column(name = "country_code", nullable = false, length = 2) String countryCode
    ) {}
}
