package com.playslot.venue.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.playslot.catalog.application.port.in.VenueReviewCatalog;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.booking.application.port.in.ActiveCourtClaims;
import com.playslot.identity.application.port.in.GrantPartnerRole;
import com.playslot.notification.application.port.in.QueueVenueDecisionEmail;
import com.playslot.search.application.port.in.NearbyVenues;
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
    private final CourtInventoryGates inventory;
    private final ObjectMapper json;
    private final NearbyVenues nearbyVenues;
    private final ActiveCourtClaims claims;
    private final Clock clock;
    private final QueueVenueDecisionEmail notifications;

    ManageOwnerOnboarding(OnboardingStore store, VenueReviewCatalog catalog, GrantPartnerRole roles,
                          CourtInventoryGates inventory, ObjectMapper json, NearbyVenues nearbyVenues,
                          ActiveCourtClaims claims, Clock clock, QueueVenueDecisionEmail notifications) {
        this.nearbyVenues = nearbyVenues;
        this.store = store;
        this.catalog = catalog;
        this.roles = roles;
        this.inventory = inventory;
        this.json = json;
        this.claims = claims;
        this.clock = clock;
        this.notifications = notifications;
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
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public List<Summary> memberVenues(UUID actor) {
        return catalog.summaries(store.venuesFor(actor)).stream()
            .map(row -> new Summary(row.venueId(), row.name(), row.publicationState(), row.approvalState())).toList();
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Options options(UUID actor) {
        var options = catalog.options();
        return new Options(options.sports().stream().map(sport -> new SportOption(sport.id(), sport.name())).toList(),
            options.amenities());
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #actor)")
    public Venue reviewVenue(UUID actor, UUID venueId) {
        requireReviewer(actor);
        return view(venue(venueId, false), "/api/v1/admin/venues/");
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #actor)")
    public ReviewHistory reviewHistory(UUID actor, UUID venueId, long before, int limit) {
        requireReviewer(actor);
        venue(venueId, false);
        var entries = store.venueReviewHistory(venueId, before, limit + 1);
        return entries.size() <= limit ? new ReviewHistory(entries, null)
            : new ReviewHistory(List.copyOf(entries.subList(0, limit)), entries.get(limit - 1).id());
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Venue lifecycle(UUID actor, UUID venueId, Lifecycle action, long version, String key) {
        List<UUID> courtIds = action == Lifecycle.SUBMIT ? List.of() : catalog.courtIds(venueId);
        inventory.lock(courtIds);
        var current = venue(venueId, true);
        requireMembership(venueId, actor, Set.of("OWNER"));
        requireApprovedPartner(actor);
        // Keep the existing submission operation key and fingerprint for PS-036 retries.
        String operation = "venue:" + action.name().toLowerCase(java.util.Locale.ROOT) + ":" + venueId;
        return once(actor, operation, key, version, () -> {
            requireVersion(current, version);
            if (action == Lifecycle.SUBMIT) {
                if ("PUBLISHED".equals(current.publicationState())
                    || !Set.of("NOT_SUBMITTED", "CHANGES_REQUESTED").contains(current.approvalState())) {
                    throw new Rejected(STATE_CONFLICT);
                }
                var updated = catalog.transition(venueId, "IN_REVIEW", true);
                store.audit(actor, null, venueId, "VENUE_SUBMITTED", null);
                return view(updated);
            }
            if (!courtIds.equals(catalog.courtIds(venueId))) {
                throw new Rejected(COURTS_CHANGED);
            }
            boolean published = "PUBLISHED".equals(current.publicationState());
            if (action == Lifecycle.PUBLISH
                ? published || !"APPROVED".equals(current.approvalState()) || !catalog.hasEligibleCourt(venueId)
                : !published) {
                throw new Rejected(STATE_CONFLICT);
            }
            String next = action == Lifecycle.PUBLISH ? "PUBLISHED" : "WITHDRAWN";
            var updated = catalog.setPublication(venueId, next);
            store.audit(actor, null, venueId, "VENUE_" + next, null);
            return view(updated);
        });
    }

    @Override
    @PreAuthorize("permitAll()")
    public PublicVenue publicVenue(UUID venueId) {
        var row = venue(venueId, false);
        if (!"PUBLISHED".equals(row.publicationState()) || !"APPROVED".equals(row.approvalState())) {
            throw new Rejected(MISSING);
        }
        var venue = view(row);
        var courts = catalog.publicCourts(venueId).stream()
            .map(court -> new PublicCourt(court.courtId(), court.name(), court.resourceType(), court.surface(),
                court.capacity(), court.indoor(), court.sports())).toList();
        var activeAmenities = catalog.options().amenities();
        return new PublicVenue(venue.venueId(), venue.name(), venue.address(), venue.latitude(), venue.longitude(),
            venue.venueTimeZone(), venue.amenities().stream().filter(activeAmenities::contains).toList(),
            venue.media(), courts, nearbyVenues.indicativePrice(venueId));
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Venue edit(UUID actor, UUID venueId, long version, Edit update, String key) {
        var current = venue(venueId, true);
        requireMembership(venueId, actor, Set.of("OWNER", "MANAGER"));
        return once(actor, "venue:edit:" + venueId, key, new EditCommand(version, update), () -> {
            requireVersion(current, version);
            if ("PUBLISHED".equals(current.publicationState())
                || Set.of("IN_REVIEW", "SUSPENDED").contains(current.approvalState())) {
                throw new Rejected(STATE_CONFLICT);
            }
            var address = update.address();
            try {
                var result = catalog.edit(venueId, new VenueReviewCatalog.Edit(update.name(),
                    address == null ? null : new VenueReviewCatalog.Address(address.line1(), address.line2(),
                        address.locality(), address.region(), address.postalCode(), address.countryCode()),
                    update.latitude(), update.longitude(), update.amenities()));
                store.audit(actor, null, venueId, "VENUE_UPDATED", null);
                return view(result);
            } catch (IllegalArgumentException exception) {
                throw new Rejected(INVALID_AMENITY);
            }
        });
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Court createCourt(UUID actor, UUID venueId, CourtDetails details, String key) {
        var current = venue(venueId, true);
        requireMembership(venueId, actor, Set.of("OWNER", "MANAGER"));
        Object fingerprint = details.status() == null && details.resourceType() == null && details.surface() == null
            && details.capacity() == null && details.indoor() == null
            ? new CourtCommand(details.name(), details.sportIds()) : details;
        return once(actor, "venue:court:" + venueId, key, fingerprint, Court.class, () -> {
            if ("SUSPENDED".equals(current.approvalState())) {
                throw new Rejected(STATE_CONFLICT);
            }
            UUID id = UUID.randomUUID();
            VenueReviewCatalog.Court row;
            try {
                row = catalog.createCourt(id, venueId, courtDetails(details));
            } catch (IllegalArgumentException exception) {
                throw new Rejected(INVALID_SPORT);
            }
            inventory.register(id);
            store.audit(actor, null, venueId, "COURT_CREATED", null);
            return courtView(row);
        });
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public List<Court> courts(UUID actor, UUID venueId) {
        requireMembership(venueId, actor, Set.of("OWNER", "MANAGER", "OPERATOR"));
        return catalog.courts(venueId).stream().map(ManageOwnerOnboarding::courtView).toList();
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public void requirePricingAccess(UUID actor, UUID venueId, UUID courtId) {
        requireMembership(venueId, actor, Set.of("OWNER", "MANAGER"));
        var court = catalog.court(venueId, courtId).orElseThrow(() -> new Rejected(MISSING));
        if ("RETIRED".equals(court.status()) || "SUSPENDED".equals(venue(venueId, false).approvalState())) {
            throw new Rejected(STATE_CONFLICT);
        }
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
    public Court editCourt(UUID actor, UUID venueId, UUID courtId, long version, CourtDetails details, String key) {
        catalog.court(venueId, courtId).orElseThrow(() -> new Rejected(MISSING));
        inventory.lock(List.of(courtId));
        var currentVenue = venue(venueId, true);
        requireMembership(venueId, actor, Set.of("OWNER", "MANAGER"));
        var current = catalog.court(venueId, courtId).orElseThrow(() -> new Rejected(MISSING));
        return once(actor, "court:edit:" + courtId, key, new EditCourtCommand(version, details), Court.class, () -> {
            if (current.version() != version) {
                throw new Rejected(VERSION_CONFLICT);
            }
            if ("SUSPENDED".equals(currentVenue.approvalState()) || "RETIRED".equals(current.status())) {
                throw new Rejected(STATE_CONFLICT);
            }
            boolean removesEligibility = ("ACTIVE".equals(current.status()) && details.status() != null
                && !"ACTIVE".equals(details.status()))
                || (details.sportIds() != null && !details.sportIds().containsAll(current.sportIds()));
            if (removesEligibility) {
                var now = clock.instant();
                if (claims.overlapping(courtId, now, Instant.parse("9999-12-31T23:59:59Z"), now).stream()
                    .anyMatch(claim -> claim.kind() != ActiveCourtClaims.Kind.MAINTENANCE)) {
                    throw new Rejected(RESERVED_INVENTORY);
                }
            }
            VenueReviewCatalog.Court updated;
            try {
                updated = catalog.editCourt(venueId, courtId, courtDetails(details));
            } catch (IllegalArgumentException exception) {
                throw new Rejected(INVALID_SPORT);
            }
            if ("PUBLISHED".equals(currentVenue.publicationState()) && !catalog.hasEligibleCourt(venueId)) {
                throw new Rejected(STATE_CONFLICT);
            }
            store.audit(actor, null, venueId, "COURT_UPDATED", null);
            return courtView(updated);
        });
    }

    private static VenueReviewCatalog.CourtDetails courtDetails(CourtDetails details) {
        return new VenueReviewCatalog.CourtDetails(details.name(), details.sportIds(), details.status(),
            details.resourceType(), details.surface(), details.capacity(), details.indoor());
    }

    private static Court courtView(VenueReviewCatalog.Court court) {
        return new Court(court.courtId(), court.venueId(), court.name(), court.sportIds(), court.status(),
            court.version(), court.resourceType(), court.surface(), court.capacity(), court.indoor());
    }

    private void requireMembership(UUID venueId, UUID actor, Set<String> allowed) {
        String membership = store.membership(venueId, actor).orElseThrow(() -> new Rejected(MISSING));
        if (!allowed.contains(membership)) {
            throw new Rejected(FORBIDDEN);
        }
    }

    @Override
    @PreAuthorize("@resourceAccess.isAdministrator(authentication) && @resourceAccess.isSelf(authentication, #actor)")
    public Venue decide(UUID actor, UUID venueId, long version, Decision decision, String reason, String key) {
        requireReviewer(actor);
        var courtIds = decision == Decision.SUSPEND ? catalog.courtIds(venueId) : List.<UUID>of();
        if (decision == Decision.SUSPEND) inventory.lock(courtIds);
        var current = venue(venueId, true);
        if (store.membership(venueId, actor).isPresent()) {
            throw new Rejected(FORBIDDEN);
        }
        return once(actor, "venue:decide:" + venueId, key, new ReviewCommand(version, decision, reason), () -> {
            requireVersion(current, version);
            String required = decision == Decision.SUSPEND ? "APPROVED" : "IN_REVIEW";
            if (!required.equals(current.approvalState())) {
                throw new Rejected(STATE_CONFLICT);
            }
            if (decision == Decision.SUSPEND && !courtIds.equals(catalog.courtIds(venueId))) {
                throw new Rejected(COURTS_CHANGED);
            }
            String next = switch (decision) {
                case APPROVE -> "APPROVED";
                case REJECT, REQUEST_CHANGES -> "CHANGES_REQUESTED";
                case SUSPEND -> "SUSPENDED";
            };
            var updated = catalog.transition(venueId, next, false);
            String action = decision == Decision.REJECT ? "VENUE_REJECTED" : "VENUE_" + next;
            long auditId = store.auditVenueDecision(actor, venueId, action, reason, current.approvalState(), next,
                updated.version());
            notifications.queue(auditId, venueId);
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
        return once(actor, operation, key, payload, Venue.class, command);
    }

    private <T> T once(UUID actor, String operation, String key, Object payload, Class<T> type, Supplier<T> command) {
        byte[] hash = sha256(json.writeValueAsBytes(payload));
        if (!store.reserve(actor, operation, key, hash)) {
            String response = store.response(actor, operation, key, hash)
                .orElseThrow(() -> new Rejected(IDEMPOTENCY_MISMATCH));
            return json.readValue(response, type);
        }
        T result = command.get();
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
        return view(row, "/api/v1/partner/venues/");
    }

    private static Venue view(VenueReviewCatalog.Venue row, String privateRoute) {
        var address = row.address();
        return new Venue(row.venueId(), row.name(), new Address(address.line1(), address.line2(), address.locality(),
            address.region(), address.postalCode(), address.countryCode()), row.latitude(), row.longitude(),
            row.venueTimeZone(), row.amenities(), row.media().stream().map(photo -> new PhotoLink(photo.mediaId(),
                ("PUBLISHED".equals(row.publicationState()) ? "/api/v1/venues/" : privateRoute)
                    + row.venueId() + "/media/" + photo.mediaId(), photo.altText())).toList(),
            row.publicationState(), row.approvalState(), row.version());
    }

    private record ReviewCommand(long version, Decision decision, String reason) {}
    private record EditCommand(long version, Edit edit) {}
    private record CourtCommand(String name, List<UUID> sportIds) {}
    private record EditCourtCommand(long version, CourtDetails details) {}
}
