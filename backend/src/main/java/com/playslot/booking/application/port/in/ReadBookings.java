package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReadBookings {

    record Booking(UUID bookingId, UUID courtId, UUID sportId, List<UUID> slotIds, String channel, String status,
                   Instant startsAt, Instant endsAt, Instant holdExpiresAt, String venueTimeZone,
                   long totalPaise, String currency) {}

    record Cursor(Instant asOf, Instant createdAt, UUID bookingId) {}

    record Page(List<Booking> items, Cursor nextCursor, Instant asOf) {}

    final class Missing extends RuntimeException {}

    Page customerHistory(UUID actorId, Cursor cursor, int limit);

    Booking customerDetail(UUID actorId, UUID bookingId);

    Page venueHistory(UUID actorId, UUID venueId, Cursor cursor, int limit);

    Booking venueDetail(UUID actorId, UUID venueId, UUID bookingId);
}
