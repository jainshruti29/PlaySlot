package com.playslot.search.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Location and catalog eligibility query. Distances use the WGS84 spheroid. */
public interface NearbyVenues {

    Page find(Query query);

    long MAX_PRICE_PAISE = 9_007_199_254_740_991L;

    enum CourtType { COURT, TURF }

    enum Sort { DISTANCE_ASC, PRICE_ASC, PRICE_DESC }

    record Query(double latitude, double longitude, int radiusMeters, UUID sportId,
                 CourtType courtType, List<String> amenities, Long minPricePaise, Long maxPricePaise,
                 Sort sort, int limit, Position after) {

        public Query(double latitude, double longitude, int radiusMeters, UUID sportId, int limit, Position after) {
            this(latitude, longitude, radiusMeters, sportId, null, List.of(), null, null,
                Sort.DISTANCE_ASC, limit, after);
        }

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
            if (amenities.size() > 20 || amenities.stream().anyMatch(code ->
                code == null || !code.matches("[A-Z][A-Z0-9_]{0,31}"))) {
                throw new IllegalArgumentException("Supply up to 20 canonical amenity codes");
            }
            amenities = amenities.stream().distinct().sorted().toList();
            if (invalidPrice(minPricePaise) || invalidPrice(maxPricePaise)
                || (minPricePaise != null && maxPricePaise != null && minPricePaise > maxPricePaise)) {
                throw new IllegalArgumentException("Invalid indicative price range");
            }
            Objects.requireNonNull(sort, "sort");
        }

        private static boolean invalidPrice(Long amount) {
            return amount != null && (amount < 0 || amount > MAX_PRICE_PAISE);
        }
    }

    /** Internal ordering key. A public transport must protect and bind it to the query. */
    record Position(int priceMissing, long sortPrice, long distanceMillimeters, UUID venueId, Instant anchor) {
        public Position {
            if (distanceMillimeters < 0) {
                throw new IllegalArgumentException("Distance must be non-negative");
            }
            Objects.requireNonNull(venueId, "venueId");
            Objects.requireNonNull(anchor, "anchor");
        }
    }

    record Venue(UUID venueId, String name, long distanceMeters, Long indicativePricePaise) {
        public Venue(UUID venueId, String name, long distanceMeters) {
            this(venueId, name, distanceMeters, null);
        }
    }

    record Page(List<Venue> items, Position nextPosition) {
        public Page {
            items = List.copyOf(items);
        }
    }
}
