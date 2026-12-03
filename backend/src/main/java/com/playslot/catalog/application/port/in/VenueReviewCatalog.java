package com.playslot.catalog.application.port.in;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VenueReviewCatalog {
    record Address(String line1, String line2, String locality, String region, String postalCode, String countryCode) {}
    record Draft(String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities) {}
    record Venue(UUID venueId, String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities, List<Photo> media, String publicationState, String approvalState, long version) {}
    record Photo(UUID mediaId, String altText, String contentType) {}
    record Summary(UUID venueId, String name, String publicationState, String approvalState) {}
    record SportOption(UUID id, String name) {}
    record Options(List<SportOption> sports, List<String> amenities) {}
    record Edit(String name, Address address, Double latitude, Double longitude, List<String> amenities) {}

    Venue create(UUID id, Draft draft);
    Optional<Venue> find(UUID id, boolean lock);
    List<Summary> summaries(List<UUID> venueIds);
    Options options();
    Venue transition(UUID id, String state, boolean submitted);
    Venue edit(UUID id, Edit edit);
    Venue setPublication(UUID id, String state);
    record Court(UUID courtId, UUID venueId, String name, List<UUID> sportIds, String status, long version,
                 String resourceType, String surface, Integer capacity, Boolean indoor) {}
    record CourtDetails(String name, List<UUID> sportIds, String status, String resourceType, String surface,
                        Integer capacity, Boolean indoor) {}
    Court createCourt(UUID id, UUID venueId, CourtDetails details);
    List<Court> courts(UUID venueId);
    record PublicCourt(UUID courtId, String name, String resourceType, String surface, Integer capacity,
                       Boolean indoor, List<String> sports) {}
    List<PublicCourt> publicCourts(UUID venueId);
    Optional<Court> court(UUID venueId, UUID courtId);
    Court editCourt(UUID venueId, UUID courtId, CourtDetails details);
    List<UUID> courtIds(UUID venueId);
    boolean hasEligibleCourt(UUID venueId);
    Optional<Photo> photo(UUID venueId, UUID mediaId);
    Optional<Photo> attachPhoto(UUID venueId, UUID mediaId, String altText, String contentType);
}
