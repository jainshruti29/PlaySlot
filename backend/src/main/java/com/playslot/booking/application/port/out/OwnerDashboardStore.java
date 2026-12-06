package com.playslot.booking.application.port.out;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadOwnerDashboard.Court;
import com.playslot.booking.application.port.in.ReadOwnerDashboard.Reservation;

public interface OwnerDashboardStore {
    Optional<ZoneId> timeZone(UUID venueId);

    List<Court> courts(UUID venueId, Instant from, Instant until);

    List<Reservation> upcoming(UUID venueId, Instant now, Instant until);
}
