package com.playslot.availability.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.in.GenerateSlots;
import com.playslot.availability.application.port.out.SlotProjection;
import com.playslot.availability.domain.SlotGrid.Interval;
import com.playslot.booking.application.port.in.ActiveCourtClaims;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GenerateSlotInventory implements GenerateSlots {

    private final VenueScheduleCatalog calendar;
    private final CourtInventoryGates gates;
    private final SlotProjection slots;
    private final CourtSlotCalendar slotCalendar;
    private final ActiveCourtClaims claims;
    private final Clock clock;
    private final SlotGenerationSettings settings;

    GenerateSlotInventory(VenueScheduleCatalog calendar, CourtInventoryGates gates, SlotProjection slots,
                          CourtSlotCalendar slotCalendar, ActiveCourtClaims claims, Clock clock,
                          SlotGenerationSettings settings) {
        this.calendar = calendar;
        this.gates = gates;
        this.slots = slots;
        this.slotCalendar = slotCalendar;
        this.claims = claims;
        this.clock = clock;
        this.settings = settings;
    }

    @Override
    public int horizonDays() {
        return settings.horizonDays();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Target> targets() {
        var now = clock.instant();
        return calendar.generationCourts().stream()
            .map(court -> new Target(court.courtId(), now.atZone(ZoneId.of(court.timeZone())).toLocalDate()))
            .toList();
    }

    @Override
    @Transactional
    public Result generate(UUID courtId, LocalDate date) {
        gates.lock(List.of(courtId));
        var court = calendar.generationCourt(courtId)
            .orElseThrow(() -> new IllegalArgumentException("Unknown physical court"));
        var zone = ZoneId.of(court.timeZone());
        var now = clock.instant();
        var today = now.atZone(zone).toLocalDate();
        if (date.isBefore(today) || !date.isBefore(today.plusDays(horizonDays()))) {
            return new Result(0, 0);
        }

        var day = CourtSlotCalendar.day(date, zone);
        List<Interval> desired = court.eligible()
            ? slotCalendar.cells(court.venueId(), courtId, date, zone, now) : List.of();
        var protectedIntervals = claims.overlapping(courtId, day.start(), day.end(), now).stream()
            .filter(claim -> claim.kind() != ActiveCourtClaims.Kind.MAINTENANCE)
            .map(claim -> new Interval(claim.startsAt(), claim.endsAt())).toList();
        return slots.reconcile(courtId, date, day, desired, protectedIntervals, now);
    }
}
