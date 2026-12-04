package com.playslot.venue.application.port.in;

import java.util.UUID;

public interface VenueBookingAccess {
    boolean canReadReservations(UUID actorId, UUID venueId);

    boolean canCancelReservations(UUID actorId, UUID venueId, boolean lockMembership);
}
