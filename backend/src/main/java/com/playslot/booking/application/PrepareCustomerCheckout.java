package com.playslot.booking.application;

import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import com.playslot.availability.application.port.in.ReservationSlots;
import com.playslot.booking.application.port.in.ActiveCourtClaims;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.booking.application.port.in.CustomerCheckout;
import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.in.ReserveSlots;
import com.playslot.booking.application.port.in.ReserveSlots.Failure;
import com.playslot.booking.application.port.in.ReserveSlots.Rejected;
import com.playslot.booking.application.port.out.CheckoutQuotes;
import com.playslot.booking.application.port.out.CheckoutQuotes.Snapshot;
import com.playslot.booking.application.port.out.ReservationStore;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import com.playslot.pricing.application.port.in.PricingRules;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PrepareCustomerCheckout implements CustomerCheckout {

    private final CheckoutQuotes quotes;
    private final ReservationStore inventory;
    private final CourtInventoryGates gates;
    private final ActiveCourtClaims claims;
    private final ReservationSlots slots;
    private final VenueScheduleCatalog catalog;
    private final PricingRules pricing;
    private final ReserveSlots reservations;

    PrepareCustomerCheckout(CheckoutQuotes quotes, ReservationStore inventory, CourtInventoryGates gates,
                            ReservationSlots slots, ActiveCourtClaims claims, VenueScheduleCatalog catalog, PricingRules pricing,
                            ReserveSlots reservations) {
        this.quotes = quotes;
        this.inventory = inventory;
        this.gates = gates;
        this.slots = slots;
        this.claims = claims;
        this.catalog = catalog;
        this.pricing = pricing;
        this.reservations = reservations;
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Quote quote(UUID actorId, String key, Selection selection) {
        requireKey(key);
        if (selection == null || selection.courtId() == null || selection.sportId() == null
                || selection.slotIds() == null || selection.slotIds().isEmpty() || selection.slotIds().size() > 48
                || selection.slotIds().stream().anyMatch(java.util.Objects::isNull)
                || new HashSet<>(selection.slotIds()).size() != selection.slotIds().size()) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }

        var prior = quotes.byKey(actorId, key);
        if (prior.isPresent()) {
            return replay(prior.get(), selection);
        }
        var court = selection.courtId();
        if (catalog.publicVenue(null, court).isEmpty()) {
            throw new ReadBookings.Missing();
        }
        gates.lock(List.of(court));
        prior = quotes.byKey(actorId, key);
        if (prior.isPresent()) {
            return replay(prior.get(), selection);
        }
        var now = inventory.databaseTime();
        var venue = catalog.publicVenue(null, court).orElseThrow(ReadBookings.Missing::new);
        var eligible = slots.eligible(court, selection.sportId(), now, selection.slotIds());
        if (eligible.size() != selection.slotIds().size()) {
            throw new Rejected(Failure.SLOT_UNAVAILABLE);
        }
        for (int index = 1; index < eligible.size(); index++) {
            if (!eligible.get(index - 1).end().equals(eligible.get(index).start())) {
                throw new Rejected(Failure.INVALID_REQUEST);
            }
        }
        if (!claims.overlapping(court, eligible.getFirst().start(), eligible.getLast().end(), now).isEmpty()) {
            throw new Rejected(Failure.SLOT_UNAVAILABLE);
        }
        var cells = eligible.stream().map(slot -> new PricingRules.Cell(slot.start(), slot.end())).toList();
        PricingRules.Selection priced;
        try {
            priced = pricing.price(court, selection.sportId(), cells)
                .filter(value -> value.totalPaise() > 0)
                .orElseThrow(() -> new Rejected(Failure.SLOT_UNAVAILABLE));
        } catch (PricingRules.Rejected error) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }

        var lines = IntStream.range(0, eligible.size()).mapToObj(index -> {
            var cell = eligible.get(index);
            return new PriceLine(cell.id(), cell.start(), cell.end(), priced.lines().get(index).amountPaise());
        }).toList();
        var quote = new Quote(UUID.randomUUID(), court, selection.sportId(), lines.stream().map(PriceLine::slotId).toList(),
            now.plus(5, ChronoUnit.MINUTES), priced.totalPaise(), "INR", venue.timeZone(), lines);
        var snapshot = new Snapshot(quote, priced.lines().stream().map(PricingRules.Line::rateRevisionId).toList());
        return quotes.insert(actorId, key, snapshot) ? quote : replay(quotes.byKey(actorId, key).orElseThrow(), selection);
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    public ReadBookings.Booking reserve(UUID actorId, String key, UUID quoteId) {
        requireKey(key);
        var snapshot = quotes.byId(actorId, quoteId).orElseThrow(ReadBookings.Missing::new);
        var quote = snapshot.quote();
        var items = IntStream.range(0, quote.lines().size()).mapToObj(index -> {
            var line = quote.lines().get(index);
            return new ReserveSlots.Item(line.slotId(), line.amountPaise(), snapshot.rateRevisionIds().get(index));
        }).toList();
        var hold = reservations.reserve(actorId, key, new ReserveSlots.Quote(quoteId, actorId, quote.courtId(),
            quote.sportId(), quote.expiresAt(), items, "{\"version\":1}"));
        return new ReadBookings.Booking(hold.bookingId(), quote.courtId(), quote.sportId(), quote.slotIds(),
            "CUSTOMER", "PENDING_PAYMENT", quote.lines().getFirst().startsAt(), quote.lines().getLast().endsAt(),
            hold.expiresAt(), quote.venueTimeZone(), quote.amountPaise(), quote.currency());
    }

    private static Quote replay(Snapshot snapshot, Selection selection) {
        var quote = snapshot.quote();
        if (!quote.courtId().equals(selection.courtId()) || !quote.sportId().equals(selection.sportId())
                || !new HashSet<>(quote.slotIds()).equals(new HashSet<>(selection.slotIds()))) {
            throw new Rejected(Failure.IDEMPOTENCY_MISMATCH);
        }
        return quote;
    }

    private static void requireKey(String key) {
        if (key == null || key.isBlank() || !key.equals(key.strip()) || key.length() > 128 || key.indexOf(0) >= 0) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }
    }
}
