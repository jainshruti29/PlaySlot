package com.playslot.venue.application;

import java.util.Set;
import java.util.UUID;

import com.playslot.venue.application.port.in.VenueBookingAccess;
import com.playslot.venue.application.port.out.OnboardingStore;
import org.springframework.stereotype.Service;

@Service
class CheckVenueBookingAccess implements VenueBookingAccess {

    private static final Set<String> READERS = Set.of("OWNER", "MANAGER", "OPERATOR");
    private final OnboardingStore memberships;

    CheckVenueBookingAccess(OnboardingStore memberships) {
        this.memberships = memberships;
    }

    @Override
    public boolean canReadOwnerDashboard(UUID actorId, UUID venueId) {
        return memberships.currentMembership(venueId, actorId).filter("OWNER"::equals).isPresent();
    }

    @Override
    public boolean canReadReservations(UUID actorId, UUID venueId) {
        return memberships.currentMembership(venueId, actorId).filter(READERS::contains).isPresent();
    }

    @Override
    public boolean canCancelReservations(UUID actorId, UUID venueId, boolean lockMembership) {
        var membership = lockMembership ? memberships.membership(venueId, actorId)
            : memberships.currentMembership(venueId, actorId);
        return membership.filter(role -> "OWNER".equals(role) || "MANAGER".equals(role)).isPresent();
    }
}
