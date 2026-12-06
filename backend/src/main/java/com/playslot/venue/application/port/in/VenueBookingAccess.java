package com.playslot.venue.application.port.in;

import java.util.UUID;

public interface VenueBookingAccess {
    boolean canReadOwnerDashboard(UUID actorId, UUID venueId);

    boolean canReadReservations(UUID actorId, UUID venueId);

    boolean canCancelReservations(UUID actorId, UUID venueId, boolean lockMembership);
}
