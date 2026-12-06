package com.playslot.venue.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OwnerOnboarding {
    record Application(UUID applicantId, String status) {}
    record Address(String line1, String line2, String locality, String region, String postalCode, String countryCode) {}
    record Draft(String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities) {}
    record Venue(UUID venueId, String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities, List<PhotoLink> media, String publicationState, String approvalState, long version) {}
    record PublicVenue(UUID venueId, String name, Address address, double latitude, double longitude, String venueTimeZone,
                       List<String> amenities, List<PhotoLink> media, List<PublicCourt> courts,
                       Long indicativePricePaise) {}
    record PublicCourt(UUID courtId, String name, String resourceType, String surface, Integer capacity,
                       Boolean indoor, List<String> sports) {}
    record PhotoLink(UUID mediaId, String url, String altText) {}
    record Summary(UUID venueId, String name, String publicationState, String approvalState) {}
    record ReviewEntry(long id, UUID actorId, String action, String reasonCode, String previousState,
                       String resultingState, Long resultingVersion, Instant recordedAt) {}
    record ReviewHistory(List<ReviewEntry> items, Long nextBefore) {}
    record SportOption(UUID id, String name) {}
    record Options(List<SportOption> sports, List<String> amenities) {}
    record Edit(String name, Address address, Double latitude, Double longitude, List<String> amenities) {}
    record Court(UUID courtId, UUID venueId, String name, List<UUID> sportIds, String status, long version,
                 String resourceType, String surface, Integer capacity, Boolean indoor) {
        public Court { resourceType = resourceType == null ? "COURT" : resourceType; }
    }
    record CourtDetails(String name, List<UUID> sportIds, String status, String resourceType, String surface,
                        Integer capacity, Boolean indoor) {}
    enum Lifecycle { SUBMIT, PUBLISH, WITHDRAW }
    enum Decision { APPROVE, REQUEST_CHANGES, REJECT, SUSPEND }
    enum ApplicationDecision { APPROVE, REJECT }
    enum Failure { FORBIDDEN, MISSING, STATE_CONFLICT, VERSION_CONFLICT, PARTNER_APPROVAL_REQUIRED,
        IDEMPOTENCY_MISMATCH, INVALID_AMENITY, INVALID_SPORT, COURTS_CHANGED,
        INVALID_MEDIA, MEDIA_SIZE, MEDIA_LIMIT, MEDIA_UNAVAILABLE, INVALID_SCHEDULE, SCHEDULE_CONFLICT, RESERVED_INVENTORY }

    final class Rejected extends RuntimeException {
        private final Failure failure;
        public Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }
        public Failure failure() { return failure; }
    }

    Application apply(UUID actor);
    Application myApplication(UUID actor);
    Application reviewApplication(UUID actor, UUID applicant, ApplicationDecision decision, String reason);
    Venue create(UUID actor, Draft draft, String key);
    Venue memberVenue(UUID actor, UUID venueId);
    List<Summary> memberVenues(UUID actor);
    Options options(UUID actor);
    Venue reviewVenue(UUID actor, UUID venueId);
    ReviewHistory reviewHistory(UUID actor, UUID venueId, long before, int limit);
    Venue lifecycle(UUID actor, UUID venueId, Lifecycle action, long version, String key);
    Venue decide(UUID actor, UUID venueId, long version, Decision decision, String reason, String key);
    Venue edit(UUID actor, UUID venueId, long version, Edit update, String key);
    PublicVenue publicVenue(UUID venueId);
    Court createCourt(UUID actor, UUID venueId, CourtDetails details, String key);
    List<Court> courts(UUID actor, UUID venueId);
    void requirePricingAccess(UUID actor, UUID venueId, UUID courtId);
    Court editCourt(UUID actor, UUID venueId, UUID courtId, long version, CourtDetails details, String key);
}
