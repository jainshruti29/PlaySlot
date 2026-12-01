package com.playslot.catalog.application.port.in;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VenueReviewCatalog {
    record Address(String line1, String line2, String locality, String region, String postalCode, String countryCode) {}
    record Draft(String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities) {}
    record Venue(UUID venueId, String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities, List<String> media, String publicationState, String approvalState, long version) {}

    Venue create(UUID id, Draft draft);
    Optional<Venue> find(UUID id, boolean lock);
    Venue transition(UUID id, String state, boolean submitted);
}
