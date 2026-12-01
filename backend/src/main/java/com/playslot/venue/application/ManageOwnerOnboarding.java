package com.playslot.venue.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import java.util.function.Supplier;

import com.playslot.catalog.application.port.in.VenueReviewCatalog;
import com.playslot.identity.application.port.in.GrantPartnerRole;
import com.playslot.venue.application.port.in.OwnerOnboarding;
import com.playslot.venue.application.port.out.OnboardingStore;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static com.playslot.venue.application.port.in.OwnerOnboarding.Failure.*;

@Service
@Transactional
@PreAuthorize("@resourceAccess.isSelf(authentication, #actor)")
class ManageOwnerOnboarding implements OwnerOnboarding {

    private final OnboardingStore store;
    private final VenueReviewCatalog catalog;
    private final GrantPartnerRole roles;
    private final ObjectMapper json;

    ManageOwnerOnboarding(OnboardingStore store, VenueReviewCatalog catalog, GrantPartnerRole roles, ObjectMapper json) {
        this.store = store;
        this.catalog = catalog;
        this.roles = roles;
        this.json = json;
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actor)")
    public Application apply(UUID actor) {
        if (store.apply(actor)) {
            store.audit(actor, actor, null, "OWNER_APPLIED", null);
        }
        return myApplication(actor);
    }

    @Override
    public Application myApplication(UUID actor) {
        return new Application(actor, store.application(actor, false).orElseThrow(() -> new Rejected(MISSING)));
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #actor)")
    public Application reviewApplication(UUID actor, UUID applicant, ApplicationDecision decision, String reason) {
        requireReviewer(actor);
        if (actor.equals(applicant)) {
            throw new Rejected(FORBIDDEN);
        }
        String current = store.application(applicant, true).orElseThrow(() -> new Rejected(MISSING));
        if (!"PENDING".equals(current)) {
            throw new Rejected(STATE_CONFLICT);
        }
        if (decision == ApplicationDecision.APPROVE && !roles.grant(applicant, actor)) {
            throw new Rejected(STATE_CONFLICT);
        }
        String next = decision == ApplicationDecision.APPROVE ? "APPROVED" : "REJECTED";
        store.decideApplication(applicant, actor, next);
        store.audit(actor, applicant, null, "OWNER_" + next, reason);
        return new Application(applicant, next);
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Venue create(UUID actor, Draft draft, String key) {
        requireApprovedPartner(actor);
        return once(actor, "venue:create", key, draft, () -> {
            UUID id = UUID.randomUUID();
            var address = draft.address();
            VenueReviewCatalog.Venue row;
            try {
                row = catalog.create(id, new VenueReviewCatalog.Draft(draft.name(),
                    new VenueReviewCatalog.Address(address.line1(), address.line2(), address.locality(),
                        address.region(), address.postalCode(), address.countryCode()),
                    draft.latitude(), draft.longitude(), draft.venueTimeZone(), draft.amenities()));
            } catch (IllegalArgumentException exception) {
                throw new Rejected(INVALID_AMENITY);
            }
            store.addOwner(id, actor);
            store.audit(actor, null, id, "VENUE_CREATED", null);
            return view(row);
        });
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Venue memberVenue(UUID actor, UUID venueId) {
        var venue = venue(venueId, false);
        store.membership(venueId, actor).orElseThrow(() -> new Rejected(MISSING));
        return view(venue);
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #actor)")
    public Venue reviewVenue(UUID actor, UUID venueId) {
        requireReviewer(actor);
        return view(venue(venueId, false));
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Venue submit(UUID actor, UUID venueId, long version, String key) {
        requireApprovedPartner(actor);
        var current = venue(venueId, true);
        String membership = store.membership(venueId, actor).orElseThrow(() -> new Rejected(MISSING));
        if (!"OWNER".equals(membership)) {
            throw new Rejected(FORBIDDEN);
        }
        return once(actor, "venue:submit:" + venueId, key, version, () -> {
            requireVersion(current, version);
            if (!"DRAFT".equals(current.publicationState())
                || !java.util.Set.of("NOT_SUBMITTED", "CHANGES_REQUESTED").contains(current.approvalState())) {
                throw new Rejected(STATE_CONFLICT);
            }
            var updated = catalog.transition(venueId, "IN_REVIEW", true);
            store.audit(actor, null, venueId, "VENUE_SUBMITTED", null);
            return view(updated);
        });
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #actor)")
    public Venue decide(UUID actor, UUID venueId, long version, Decision decision, String reason, String key) {
        requireReviewer(actor);
        var current = venue(venueId, true);
        if (store.membership(venueId, actor).isPresent()) {
            throw new Rejected(FORBIDDEN);
        }
        return once(actor, "venue:decide:" + venueId, key, new ReviewCommand(version, decision, reason), () -> {
            requireVersion(current, version);
            if (!"IN_REVIEW".equals(current.approvalState())) {
                throw new Rejected(STATE_CONFLICT);
            }
            String next = decision == Decision.APPROVE ? "APPROVED" : "CHANGES_REQUESTED";
            var updated = catalog.transition(venueId, next, false);
            store.audit(actor, null, venueId, "VENUE_" + next, reason);
            return view(updated);
        });
    }

    private VenueReviewCatalog.Venue venue(UUID id, boolean lock) {
        return catalog.find(id, lock).orElseThrow(() -> new Rejected(MISSING));
    }

    private void requireApprovedPartner(UUID userId) {
        if (!store.application(userId, false).filter("APPROVED"::equals).isPresent()) {
            throw new Rejected(PARTNER_APPROVAL_REQUIRED);
        }
    }

    private void requireReviewer(UUID actor) {
        if (!store.reviewer(actor)) {
            throw new Rejected(FORBIDDEN);
        }
    }

    private static void requireVersion(VenueReviewCatalog.Venue venue, long version) {
        if (venue.version() != version) {
            throw new Rejected(VERSION_CONFLICT);
        }
    }

    private Venue once(UUID actor, String operation, String key, Object payload, Supplier<Venue> command) {
        byte[] hash = sha256(json.writeValueAsBytes(payload));
        if (!store.reserve(actor, operation, key, hash)) {
            String response = store.response(actor, operation, key, hash)
                .orElseThrow(() -> new Rejected(IDEMPOTENCY_MISMATCH));
            return json.readValue(response, Venue.class);
        }
        Venue result = command.get();
        store.saveResponse(actor, operation, key, json.writeValueAsString(result));
        return result;
    }

    private static byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private static Venue view(VenueReviewCatalog.Venue row) {
        var address = row.address();
        return new Venue(row.venueId(), row.name(), new Address(address.line1(), address.line2(), address.locality(),
            address.region(), address.postalCode(), address.countryCode()), row.latitude(), row.longitude(),
            row.venueTimeZone(), row.amenities(), row.media(), row.publicationState(), row.approvalState(), row.version());
    }

    private record ReviewCommand(long version, Decision decision, String reason) {}
}
