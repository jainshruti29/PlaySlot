package com.playslot.availability.application.port.in;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

public interface ReservationCalendarGuard {

    /** Called after the proposed calendar edit, while holding the affected court gates. */
    boolean preserves(UUID venueId, List<UUID> courts, ZoneId zone, Instant from, Instant to, Instant asOf);
}
