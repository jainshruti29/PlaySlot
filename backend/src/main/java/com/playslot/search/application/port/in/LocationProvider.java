package com.playslot.search.application.port.in;

import java.net.URI;
import java.util.Objects;
import java.util.Optional;

public interface LocationProvider {

    Optional<Place> geocode(AddressQuery query);

    Optional<Place> reverseGeocode(Coordinates coordinates);

    URI mapLink(Coordinates coordinates);

    record AddressQuery(String text) {
        public AddressQuery {
            if (text == null) {
                throw new IllegalArgumentException("Location text is required");
            }
            text = text.strip().replaceAll("(?U)\\s+", " ").strip();
            if (text.isEmpty() || text.length() > 256 || text.indexOf(';') >= 0
                || text.split(" ").length > 20 || text.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Invalid location text");
            }
        }
    }

    record Coordinates(double latitude, double longitude) {
        public Coordinates {
            if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
                throw new IllegalArgumentException("Coordinates must be finite WGS84 degrees");
            }
        }
    }

    record Place(String label, Coordinates coordinates) {
        public Place {
            if (label == null || label.isBlank()) {
                throw new IllegalArgumentException("Place label is required");
            }
            Objects.requireNonNull(coordinates);
        }
    }

    enum Failure { INVALID_LOCATION, QUOTA_EXCEEDED, TIMEOUT, UNAVAILABLE }

    final class LookupException extends RuntimeException {
        private final Failure failure;

        public LookupException(Failure failure) {
            super("Location lookup failed: " + failure);
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }
}
