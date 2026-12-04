package com.playslot.booking.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReserveSlots.Hold;
import com.playslot.booking.application.port.in.ReserveSlots.Quote;

public interface ReservationStore {

    record Receipt(byte[] hash, Hold hold) {}

    record Line(UUID slotId, Instant start, Instant end, long amountPaise, UUID pricingRevisionId) {}

    Receipt acquireReceipt(UUID customerId, String key, byte[] hash);

    boolean quoteUsed(UUID quoteId);

    Instant databaseTime();

    void expireOverlappingHolds(UUID courtId, Instant start, Instant end, Instant now);

    void insert(Quote quote, List<Line> lines, long total, Hold hold, Instant now);

    void completeReceipt(UUID customerId, String key, Hold hold);
}
