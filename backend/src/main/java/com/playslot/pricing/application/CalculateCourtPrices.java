package com.playslot.pricing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.catalog.application.port.in.SportsCatalog;
import com.playslot.catalog.application.port.in.VenueReviewCatalog;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import com.playslot.pricing.application.port.in.PricingRules;
import com.playslot.pricing.application.port.out.CourtRates;
import com.playslot.venue.application.port.in.OwnerOnboarding;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CalculateCourtPrices implements PricingRules {

    private final CourtRates store;
    private final VenueScheduleCatalog calendar;
    private final VenueReviewCatalog venues;
    private final SportsCatalog sports;
    private final OwnerOnboarding access;
    private final CourtInventoryGates gates;
    private final Clock clock;

    CalculateCourtPrices(CourtRates store, VenueScheduleCatalog calendar, VenueReviewCatalog venues,
                         SportsCatalog sports, OwnerOnboarding access, CourtInventoryGates gates, Clock clock) {
        this.store = store;
        this.calendar = calendar;
        this.venues = venues;
        this.sports = sports;
        this.access = access;
        this.gates = gates;
        this.clock = clock;
    }

    @Override
    @Transactional
    public Revision configure(UUID actor, UUID venueId, UUID courtId, UUID sportId, LocalDate effectiveFrom, Rates input) {
        access.requirePricingAccess(actor, venueId, courtId);
        if (effectiveFrom.getYear() < 1 || effectiveFrom.getYear() > 9999) {
            throw new Rejected(Failure.INVALID_RULES, "Use a current or future venue-local date.");
        }
        gates.lock(List.of(courtId));
        access.requirePricingAccess(actor, venueId, courtId);
        var court = calendar.generationCourt(courtId).orElseThrow(() -> new Rejected(
            Failure.INVALID_RULES, "The court is unavailable."));
        if (!supportsSport(court.venueId(), courtId, sportId)) {
            throw new Rejected(Failure.INVALID_RULES, "Use an enabled sport for this court.");
        }
        var normalized = normalize(input);
        var existing = store.find(courtId, sportId, effectiveFrom);
        if (existing.isPresent()) {
            if (existing.get().rates().equals(normalized)) {
                return existing.get();
            }
            throw new Rejected(Failure.REVISION_CONFLICT, "A different revision already applies on this date.");
        }
        var today = clock.instant().atZone(ZoneId.of(court.timeZone())).toLocalDate();
        if (effectiveFrom.isBefore(today)) {
            throw new Rejected(Failure.INVALID_RULES, "Use a current or future venue-local date.");
        }
        var revision = new Revision(UUID.randomUUID(), effectiveFrom, normalized);
        if (!store.insert(courtId, sportId, revision)) {
            throw new Rejected(Failure.REVISION_CONFLICT, "A pricing revision already applies on this date.");
        }
        return revision;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Selection> price(UUID courtId, UUID sportId, List<Cell> cells) {
        validateSelection(cells);
        var priced = priceCells(courtId, sportId, cells);
        if (priced.size() != cells.size()) {
            return Optional.empty();
        }
        var lines = cells.stream().map(priced::get).toList();
        long total = 0;
        for (var line : lines) {
            total = Math.addExact(total, line.amountPaise());
            if (total > MAX_PAISE) {
                throw new Rejected(Failure.PRICE_LIMIT, "The total exceeds the supported price range.");
            }
        }
        return Optional.of(new Selection(lines, total));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Cell, Line> priceCells(UUID courtId, UUID sportId, List<Cell> cells) {
        if (cells.isEmpty()) {
            return Map.of();
        }
        var court = calendar.generationCourt(courtId);
        if (court.isEmpty() || !court.get().eligible() || !supportsSport(court.get().venueId(), courtId, sportId)) {
            return Map.of();
        }
        return priceScopedCells(courtId, sportId, ZoneId.of(court.get().timeZone()), cells);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Cell, Line> priceScopedCells(UUID courtId, UUID sportId, ZoneId zone, List<Cell> cells) {
        if (cells.isEmpty()) {
            return Map.of();
        }
        var dates = cells.stream().map(cell -> cell.startsAt().atZone(zone).toLocalDate()).sorted().toList();
        var revisions = store.effective(courtId, sportId, dates.getFirst(), dates.getLast());
        return priceCells(zone, cells, revisions);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<CourtSport, Map<Cell, Line>> priceScopedCells(ZoneId zone, Map<CourtSport, List<Cell>> selections) {
        LocalDate first = null;
        LocalDate last = null;
        for (var cells : selections.values()) {
            for (var cell : cells) {
                LocalDate date = cell.startsAt().atZone(zone).toLocalDate();
                if (first == null || date.isBefore(first)) first = date;
                if (last == null || date.isAfter(last)) last = date;
            }
        }
        if (first == null) {
            return Map.of();
        }
        var courts = selections.keySet().stream().map(CourtSport::courtId).distinct().toList();
        var sports = selections.keySet().stream().map(CourtSport::sportId).distinct().toList();
        var revisions = store.effective(courts, sports, first, last);
        var prices = new HashMap<CourtSport, Map<Cell, Line>>();
        selections.forEach((key, cells) -> prices.put(key, priceCells(zone, cells, revisions.getOrDefault(key, List.of()))));
        return prices;
    }

    private Map<Cell, Line> priceCells(ZoneId zone, List<Cell> cells, List<Revision> revisions) {
        var lines = new HashMap<Cell, Line>();
        for (var cell : cells) {
            ZonedDateTime local = cell.startsAt().atZone(zone);
            var revision = revisions.stream().filter(candidate -> !candidate.effectiveFrom().isAfter(local.toLocalDate()))
                .findFirst();
            if (revision.isPresent() && Duration.ofMinutes(revision.get().rates().durationMinutes())
                .equals(Duration.between(cell.startsAt(), cell.endsAt()))) {
                lines.put(cell, priceCell(cell, revision.get(), local));
            }
        }
        return Map.copyOf(lines);
    }

    private boolean supportsSport(UUID venueId, UUID courtId, UUID sportId) {
        return venues.court(venueId, courtId).filter(court -> court.sportIds().contains(sportId)).isPresent()
            && sports.listEnabled().stream().anyMatch(sport -> sport.id().equals(sportId));
    }

    private static Line priceCell(Cell cell, Revision revision, ZonedDateTime local) {
        var rates = revision.rates();
        int day = local.getDayOfWeek().getValue();
        int minute = local.getHour() * 60 + local.getMinute();
        var peak = rates.peaks().stream().filter(rule -> rule.isoWeekday() == day
            && minute >= rule.startMinute() && minute < rule.endMinute()).findFirst();
        if (peak.isPresent()) {
            return new Line(cell, revision.id(), RateKind.PEAK, peak.get().pricePaise());
        }
        boolean weekend = day >= 6;
        Long dayRate = weekend ? rates.weekendPaise() : rates.weekdayPaise();
        return dayRate == null ? new Line(cell, revision.id(), RateKind.BASE, rates.basePaise())
            : new Line(cell, revision.id(), weekend ? RateKind.WEEKEND : RateKind.WEEKDAY, dayRate);
    }

    private static Rates normalize(Rates input) {
        int duration = input.durationMinutes();
        if ((duration != 15 && duration != 30 && duration != 60) || invalidPrice(input.basePaise())
            || invalidPrice(input.weekdayPaise()) || invalidPrice(input.weekendPaise()) || input.peaks().size() > 96) {
            throw new Rejected(Failure.INVALID_RULES, "Use a supported duration and valid paise rates.");
        }
        var peaks = input.peaks().stream()
            .sorted(Comparator.comparingInt(Peak::isoWeekday).thenComparingInt(Peak::startMinute)).toList();
        int previousDay = 0;
        int previousEnd = 0;
        for (var peak : peaks) {
            if (peak.isoWeekday() < 1 || peak.isoWeekday() > 7 || peak.startMinute() < 0
                || peak.startMinute() >= peak.endMinute() || peak.endMinute() > 1440
                || invalidPrice(peak.pricePaise())
                || (peak.isoWeekday() == previousDay && peak.startMinute() < previousEnd)) {
                throw new Rejected(Failure.INVALID_RULES, "Use nonoverlapping peak windows within an ISO weekday.");
            }
            previousDay = peak.isoWeekday();
            previousEnd = peak.endMinute();
        }
        return new Rates(duration, input.basePaise(), input.weekdayPaise(), input.weekendPaise(), peaks);
    }

    private static boolean invalidPrice(Long price) {
        return price != null && (price < 0 || price > MAX_PAISE);
    }

    private static void validateSelection(List<Cell> cells) {
        if (cells.isEmpty()) {
            throw new Rejected(Failure.INVALID_SELECTION, "Select at least one slot.");
        }
        Cell previous = null;
        for (var cell : cells) {
            if (!cell.startsAt().isBefore(cell.endsAt())
                || (previous != null && !previous.endsAt().equals(cell.startsAt()))) {
                throw new Rejected(Failure.INVALID_SELECTION, "Select consecutive ordered slots.");
            }
            previous = cell;
        }
    }
}
