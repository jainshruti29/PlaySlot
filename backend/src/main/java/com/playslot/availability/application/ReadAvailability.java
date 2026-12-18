package com.playslot.availability.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.playslot.availability.application.port.in.FindAvailability;
import com.playslot.availability.application.port.out.SlotProjection;
import com.playslot.availability.domain.SlotGrid.Interval;
import com.playslot.booking.application.port.in.ActiveCourtClaims;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import com.playslot.pricing.application.port.in.PricingRules;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReadAvailability implements FindAvailability {

    private final VenueScheduleCatalog catalog;
    private final CourtSlotCalendar calendar;
    private final SlotProjection slots;
    private final ActiveCourtClaims claims;
    private final PricingRules pricing;
    private final Clock clock;
    private final SlotGenerationSettings settings;

    ReadAvailability(VenueScheduleCatalog catalog, CourtSlotCalendar calendar, SlotProjection slots,
                     ActiveCourtClaims claims, PricingRules pricing, Clock clock, SlotGenerationSettings settings) {
        this.catalog = catalog;
        this.calendar = calendar;
        this.slots = slots;
        this.claims = claims;
        this.pricing = pricing;
        this.clock = clock;
        this.settings = settings;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Venue find(Query query) {
        validate(query);
        var venue = catalog.publicVenue(query.venueId(), query.courtId()).orElseThrow(ReadAvailability::missing);
        var courts = catalog.publicCourts(venue.venueId(), query.courtId());
        if (query.courtId() != null && courts.isEmpty()) {
            throw missing();
        }
        Instant asOf = clock.instant();
        ZoneId zone = ZoneId.of(venue.timeZone());
        var today = asOf.atZone(zone).toLocalDate();
        var lastDay = today.plusDays(settings.horizonDays());
        var requested = query.date() == null ? new Interval(query.from(), query.to())
            : CourtSlotCalendar.day(query.date(), zone);
        Instant from = requested.start().isBefore(asOf) ? asOf : requested.start();
        Instant horizon = lastDay.atStartOfDay(zone).toInstant();
        Instant to = requested.end().isAfter(horizon) ? horizon : requested.end();

        var schedules = new HashMap<LocalDate, CourtSlotCalendar.VenueDay>();
        var results = courts.stream()
            .filter(court -> query.courtId() != null || query.sportId() == null
                || court.sportIds().contains(query.sportId()))
            .map(court -> new Court(court.courtId(), readCourt(venue.venueId(), court, query.sportId(), zone,
                today, lastDay, from, to, asOf, query.date(), schedules))).toList();
        return new Venue(venue.venueId(), venue.timeZone(), asOf, results);
    }

    private List<Slot> readCourt(UUID venueId, VenueScheduleCatalog.PublicCourt court, UUID sportId, ZoneId zone,
                                LocalDate today, LocalDate lastDay, Instant from, Instant to, Instant asOf,
                                LocalDate requestedDate, Map<LocalDate, CourtSlotCalendar.VenueDay> schedules) {
        if (!from.isBefore(to) || (sportId != null && !court.sportIds().contains(sportId))) {
            return List.of();
        }
        var active = requestedDate == null ? slots.active(court.courtId(), from, to)
            : slots.activeDay(court.courtId(), CourtSlotCalendar.day(requestedDate, zone));
        if (active.isEmpty()) {
            return List.of();
        }
        var blocking = claims.overlapping(court.courtId(), from, to, asOf).stream()
            .map(claim -> new Interval(claim.startsAt(), claim.endsAt())).toList();
        var date = from.atZone(zone).toLocalDate();
        var end = to.minusNanos(1).atZone(zone).toLocalDate();
        var expected = new HashSet<Interval>();
        for (var day = date.isBefore(today) ? today : date; !day.isAfter(end) && day.isBefore(lastDay);
             day = day.plusDays(1)) {
            var schedule = schedules.computeIfAbsent(day, key -> calendar.schedule(venueId, key, zone));
            expected.addAll(calendar.cells(court.courtId(), day, zone, asOf, schedule));
        }

        var eligible = active.stream().filter(slot -> expected.contains(slot.interval())
            && blocking.stream().noneMatch(claim -> claim.overlaps(slot.interval()))).toList();
        if (eligible.isEmpty()) {
            return List.of();
        }
        var sports = sportId == null ? court.sportIds() : List.of(sportId);
        var cells = eligible.stream().map(slot -> priceCell(slot.interval())).toList();
        var prices = new HashMap<PricingRules.Cell, Long>();
        for (var sport : sports) {
            pricing.priceScopedCells(court.courtId(), sport, zone, cells).forEach((cell, line) ->
                prices.merge(cell, line.amountPaise(), Math::min));
        }
        return eligible.stream().map(slot -> {
            var cell = priceCell(slot.interval());
            int minutes = Math.toIntExact(Duration.between(cell.startsAt(), cell.endsAt()).toMinutes());
            return new Slot(slot.id(), cell.startsAt(), cell.endsAt(), sports, minutes, prices.get(cell), true, "AVAILABLE");
        }).toList();
    }

    private static PricingRules.Cell priceCell(Interval interval) {
        return new PricingRules.Cell(interval.start(), interval.end());
    }

    private static void validate(Query query) {
        if ((query.venueId() == null && query.courtId() == null)
            || (query.date() == null && (query.from() == null || query.to() == null))
            || (query.date() != null && (query.from() != null || query.to() != null))) {
            throw new Rejected(Failure.INVALID_REQUEST, "Provide a local date or both UTC window boundaries.");
        }
        if (query.date() != null && (query.date().getYear() < 1 || query.date().getYear() > 9999)) {
            throw new Rejected(Failure.INVALID_WINDOW, "Use a date between years 1 and 9999.");
        }
        if (query.from() != null && (!query.from().isBefore(query.to())
            || Duration.between(query.from(), query.to()).compareTo(Duration.ofDays(31)) > 0)) {
            throw new Rejected(Failure.INVALID_WINDOW, "Use an increasing window of at most 31 days.");
        }
    }

    private static Rejected missing() {
        return new Rejected(Failure.NOT_FOUND, "The venue or court was not found.");
    }
}
