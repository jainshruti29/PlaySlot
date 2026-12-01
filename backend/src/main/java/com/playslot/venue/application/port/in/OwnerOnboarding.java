package com.playslot.venue.application.port.in;

import java.util.List;
import java.util.UUID;

public interface OwnerOnboarding {
    record Application(UUID applicantId, String status) {}
    record Address(String line1, String line2, String locality, String region, String postalCode, String countryCode) {}
    record Draft(String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities) {}
    record Venue(UUID venueId, String name, Address address, double latitude, double longitude, String venueTimeZone,
                 List<String> amenities, List<String> media, String publicationState, String approvalState, long version) {}
    enum Decision { APPROVE, REQUEST_CHANGES }
    enum ApplicationDecision { APPROVE, REJECT }
    enum Failure { FORBIDDEN, MISSING, STATE_CONFLICT, VERSION_CONFLICT, PARTNER_APPROVAL_REQUIRED,
        IDEMPOTENCY_MISMATCH, INVALID_AMENITY }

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
    Venue reviewVenue(UUID actor, UUID venueId);
    Venue submit(UUID actor, UUID venueId, long version, String key);
    Venue decide(UUID actor, UUID venueId, long version, Decision decision, String reason, String key);
}
