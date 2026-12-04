package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CustomerCheckout {

    record Selection(UUID courtId, UUID sportId, List<UUID> slotIds) {}

    record PriceLine(UUID slotId, Instant startsAt, Instant endsAt, long amountPaise) {}

    record Quote(UUID quoteId, UUID courtId, UUID sportId, List<UUID> slotIds, Instant expiresAt,
                 long amountPaise, String currency, String venueTimeZone, List<PriceLine> lines) {}

    Quote quote(UUID actorId, String key, Selection selection);

    ReadBookings.Booking reserve(UUID actorId, String key, UUID quoteId);
}
