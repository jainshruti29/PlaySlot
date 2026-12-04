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
    public boolean canReadReservations(UUID actorId, UUID venueId) {
        return memberships.currentMembership(venueId, actorId).filter(READERS::contains).isPresent();
    }
}
