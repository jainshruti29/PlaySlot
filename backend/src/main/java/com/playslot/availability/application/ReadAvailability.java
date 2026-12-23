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
import java.util.Optional;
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

        var selected = courts.stream()
            .filter(court -> query.courtId() != null || query.sportId() == null
                || court.sportIds().contains(query.sportId())).toList();
        if (!from.isBefore(to) || selected.isEmpty()) {
            return new Venue(venue.venueId(), venue.timeZone(), asOf,
                selected.stream().map(court -> new Court(court.courtId(), List.of())).toList());
        }

        var courtIds = selected.stream().map(VenueScheduleCatalog.PublicCourt::courtId).toList();
        var active = query.date() != null && courtIds.size() == 1
            ? Map.of(courtIds.getFirst(), slots.activeDay(courtIds.getFirst(), requested))
            : slots.active(courtIds, from, to);
        var blocking = claims.overlapping(courtIds, from, to, asOf);
        var schedules = new HashMap<LocalDate, DayInputs>();
        var selections = new HashMap<PricingRules.CourtSport, List<PricingRules.Cell>>();
        var inventory = new HashMap<UUID, List<SlotProjection.StoredSlot>>();
        var firstDay = from.atZone(zone).toLocalDate();
        var endDay = to.minusNanos(1).atZone(zone).toLocalDate();
        for (var court : selected) {
            UUID id = court.courtId();
            var sports = sports(court, query.sportId());
            if (sports.isEmpty() || active.getOrDefault(id, List.of()).isEmpty()) {
                continue;
            }
            var expected = new HashSet<Interval>();
            for (var day = firstDay; !day.isAfter(endDay) && day.isBefore(lastDay);
                 day = day.plusDays(1)) {
                var input = schedules.computeIfAbsent(day, key -> new DayInputs(
                    calendar.schedule(venue.venueId(), key, zone), catalog.courtExceptions(courtIds, key),
                    slots.durations(courtIds, key)));
                expected.addAll(calendar.cells(id, day, zone, asOf, input.schedule(),
                    Optional.ofNullable(input.exceptions().get(id)), input.durations().getOrDefault(id, 60)));
            }
            var occupied = blocking.getOrDefault(id, List.of()).stream()
                .map(claim -> new Interval(claim.startsAt(), claim.endsAt())).toList();
            var eligible = active.get(id).stream().filter(slot -> expected.contains(slot.interval())
                && occupied.stream().noneMatch(claim -> claim.overlaps(slot.interval()))).toList();
            inventory.put(id, eligible);
            var cells = eligible.stream().map(slot -> priceCell(slot.interval())).toList();
            sports.forEach(sport -> selections.put(new PricingRules.CourtSport(id, sport), cells));
        }
        var prices = pricing.priceScopedCells(zone, selections);
        var results = selected.stream().map(court -> new Court(court.courtId(), render(
            inventory.getOrDefault(court.courtId(), List.of()), court.courtId(), sports(court, query.sportId()),
            prices))).toList();
        return new Venue(venue.venueId(), venue.timeZone(), asOf, results);
    }

    private static List<UUID> sports(VenueScheduleCatalog.PublicCourt court, UUID sport) {
        return sport == null ? court.sportIds() : court.sportIds().contains(sport) ? List.of(sport) : List.of();
    }

    private static List<Slot> render(List<SlotProjection.StoredSlot> eligible, UUID courtId, List<UUID> sports,
                                     Map<PricingRules.CourtSport, Map<PricingRules.Cell, PricingRules.Line>> priced) {
        var prices = new HashMap<PricingRules.Cell, Long>();
        for (var sport : sports) {
            priced.getOrDefault(new PricingRules.CourtSport(courtId, sport), Map.of()).forEach((cell, line) ->
                prices.merge(cell, line.amountPaise(), Math::min));
        }
        return eligible.stream().map(slot -> {
            var cell = priceCell(slot.interval());
            int minutes = Math.toIntExact(Duration.between(cell.startsAt(), cell.endsAt()).toMinutes());
            return new Slot(slot.id(), cell.startsAt(), cell.endsAt(), sports, minutes, prices.get(cell), true, "AVAILABLE");
        }).toList();
    }

    private record DayInputs(CourtSlotCalendar.VenueDay schedule,
                             Map<UUID, List<VenueScheduleCatalog.Window>> exceptions,
                             Map<UUID, Integer> durations) {}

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
