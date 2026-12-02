package com.playslot.search.application.port.in;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Location and catalog eligibility query. Distances use the WGS84 spheroid. */
public interface NearbyVenues {

    Page find(Query query);

    record Query(double latitude, double longitude, int radiusMeters, UUID sportId, int limit, Position after) {
        public Query {
            if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
                throw new IllegalArgumentException("Coordinates must be finite WGS84 degrees");
            }
            if (radiusMeters < 1 || radiusMeters > 50_000) {
                throw new IllegalArgumentException("Radius must be between 1 and 50000 meters");
            }
            if (limit < 1 || limit > 100) {
                throw new IllegalArgumentException("Limit must be between 1 and 100");
            }
        }
    }

    /** Internal ordering key. A public transport must protect and bind it to the query. */
    record Position(long distanceMillimeters, UUID venueId) {
        public Position {
            if (distanceMillimeters < 0) {
                throw new IllegalArgumentException("Distance must be non-negative");
            }
            Objects.requireNonNull(venueId, "venueId");
        }
    }

    record Venue(UUID venueId, String name, long distanceMeters) {}

    record Page(List<Venue> items, Position nextPosition) {
        public Page {
            items = List.copyOf(items);
        }
    }
}
