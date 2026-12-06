package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ReadOwnerDashboard {
    record Court(UUID courtId, String name, long reservations, long bookedSlots, long bookableSlots,
                 String grossBookingValuePaise) {}

    record Reservation(UUID bookingId, String courtName, Instant startsAt, Instant endsAt, String channel) {}

    record Dashboard(String timeZone, LocalDate fromDate, LocalDate untilDateExclusive, Instant asOf,
                     String currency, long bookedSlots, long bookableSlots, String grossBookingValuePaise,
                     List<Court> courts, List<Reservation> upcoming) {}

    Dashboard read(UUID actorId, UUID venueId);
}
