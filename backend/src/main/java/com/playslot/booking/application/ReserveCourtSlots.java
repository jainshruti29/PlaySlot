package com.playslot.booking.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.in.ReservationSlots;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.booking.application.port.in.ReserveSlots;
import com.playslot.booking.application.port.out.ReservationStore;
import com.playslot.booking.application.port.out.ReservationStore.Line;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReserveCourtSlots implements ReserveSlots {

    private static final long MAX_PAISE = 9_007_199_254_740_991L;
    private final CourtInventoryGates gates;
    private final ReservationSlots slots;
    private final ReservationStore store;
    private final Duration holdDuration;

    ReserveCourtSlots(CourtInventoryGates gates, ReservationSlots slots, ReservationStore store,
                      @Value("${playslot.booking.hold-duration}") Duration holdDuration) {
        if (holdDuration.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("Booking hold duration must be at least one millisecond");
        }
        this.gates = gates;
        this.slots = slots;
        this.store = store;
        this.holdDuration = holdDuration;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Hold reserve(UUID customerId, String key, Quote quote) {
        if (customerId == null || quote == null || !customerId.equals(quote.customerId())
                || quote.id() == null || key == null || key.isBlank() || !key.equals(key.strip())
                || key.length() > 128 || key.indexOf(0) >= 0) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }

        byte[] hash = fingerprint(quote.id());
        var existing = store.acquireReceipt(customerId, key, hash);
        if (existing.isPresent()) {
            var receipt = existing.get();
            if (!MessageDigest.isEqual(hash, receipt.hash())) {
                throw new Rejected(Failure.IDEMPOTENCY_MISMATCH);
            }
            return receipt.hold();
        }

        if (quote.courtId() == null || quote.sportId() == null || quote.expiresAt() == null
                || quote.cancellationPolicySnapshot() == null || quote.items().isEmpty()) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }

        var requested = new HashMap<UUID, Item>();
        long total = 0;
        for (var item : quote.items()) {
            if (item.slotId() == null || item.amountPaise() < 0 || item.amountPaise() > MAX_PAISE - total
                    || requested.putIfAbsent(item.slotId(), item) != null) {
                throw new Rejected(Failure.INVALID_REQUEST);
            }
            total += item.amountPaise();
        }
        if (total == 0) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }

        gates.lock(List.of(quote.courtId()));
        var now = store.databaseTime();
        if (store.quoteUsed(quote.id())) {
            throw new Rejected(Failure.QUOTE_USED);
        }
        if (!quote.expiresAt().isAfter(now)) {
            throw new Rejected(Failure.QUOTE_EXPIRED);
        }

        var eligible = slots.eligible(quote.courtId(), quote.sportId(), now, List.copyOf(requested.keySet()));
        if (eligible.size() != requested.size()) {
            throw new Rejected(Failure.SLOT_UNAVAILABLE);
        }
        List<Line> lines = new ArrayList<>();
        for (var slot : eligible) {
            if (!lines.isEmpty() && !lines.getLast().end().equals(slot.start())) {
                throw new Rejected(Failure.SLOT_UNAVAILABLE);
            }
            var item = requested.get(slot.id());
            lines.add(new Line(slot.id(), slot.start(), slot.end(), item.amountPaise(), item.pricingRevisionId()));
        }
        var start = lines.getFirst().start();
        var end = lines.getLast().end();
        now = store.databaseTime();
        if (!quote.expiresAt().isAfter(now)) {
            throw new Rejected(Failure.QUOTE_EXPIRED);
        }
        if (!start.isAfter(now)) {
            throw new Rejected(Failure.SLOT_UNAVAILABLE);
        }
        var deadline = now.plus(holdDuration).truncatedTo(ChronoUnit.MICROS);
        var hold = new Hold(UUID.randomUUID(), deadline.isBefore(start) ? deadline : start);
        store.expireOverlappingHolds(quote.courtId(), start, end, now);
        store.insert(quote, lines, total, hold, now);
        store.completeReceipt(customerId, key, hold);
        return hold;
    }

    private static byte[] fingerprint(UUID quoteId) {
        try {
            return MessageDigest.getInstance("SHA-256")
                .digest(quoteId.toString().getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JDK SHA-256 support is required", error);
        }
    }
}
