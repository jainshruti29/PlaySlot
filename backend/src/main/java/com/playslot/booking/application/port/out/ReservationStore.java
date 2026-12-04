package com.playslot.booking.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.FindActiveHold.ActiveHold;
import com.playslot.booking.application.port.in.ReserveSlots.Hold;
import com.playslot.booking.application.port.in.ReserveSlots.Quote;

public interface ReservationStore {

    record Receipt(byte[] hash, Hold hold) {}

    record Line(UUID slotId, Instant start, Instant end, long amountPaise, UUID pricingRevisionId) {}

    record CustomerHold(ActiveHold details, String status, boolean activeClaim, boolean expired) {}

    Optional<CustomerHold> customerHold(UUID customerId, UUID bookingId);

    Optional<Receipt> acquireReceipt(UUID customerId, String key, byte[] hash);

    boolean quoteUsed(UUID quoteId);

    Instant databaseTime();

    Optional<UUID> lockNextExpiredHold();

    boolean expireLockedHold(UUID bookingId, Instant now);

    void expireOverlappingHolds(UUID courtId, Instant start, Instant end, Instant now);

    void insert(Quote quote, List<Line> lines, long total, Hold hold, Instant now);

    void completeReceipt(UUID customerId, String key, Hold hold);
}
