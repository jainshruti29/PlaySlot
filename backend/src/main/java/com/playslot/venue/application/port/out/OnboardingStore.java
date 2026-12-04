package com.playslot.venue.application.port.out;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

public interface OnboardingStore {
    boolean apply(UUID userId);
    Optional<String> application(UUID userId, boolean lock);
    void decideApplication(UUID userId, UUID reviewer, String status);
    boolean reviewer(UUID userId);
    Optional<String> membership(UUID venueId, UUID userId);

    Optional<String> currentMembership(UUID venueId, UUID userId);
    List<UUID> venuesFor(UUID userId);
    void addOwner(UUID venueId, UUID userId);
    void audit(UUID actor, UUID applicant, UUID venue, String action, String reason);
    void auditSchedule(UUID actor, UUID venue, String action, String changeJson);
    boolean reserve(UUID actor, String operation, String key, byte[] hash);
    Optional<String> response(UUID actor, String operation, String key, byte[] hash);
    void saveResponse(UUID actor, String operation, String key, String response);
}
