package com.playslot.availability.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.in.GenerateSlots;
import com.playslot.availability.application.port.out.SlotProjection;
import com.playslot.availability.domain.SlotGrid;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GenerateSlotInventory implements GenerateSlots {

    private final VenueScheduleCatalog calendar;
    private final CourtInventoryGates gates;
    private final SlotProjection slots;
    private final Clock clock;

    GenerateSlotInventory(VenueScheduleCatalog calendar, CourtInventoryGates gates, SlotProjection slots, Clock clock) {
        this.calendar = calendar;
        this.gates = gates;
        this.slots = slots;
        this.clock = clock;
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
        if (date.isBefore(today) || !date.isBefore(today.plusDays(HORIZON_DAYS))) {
            return new Result(0, 0);
        }

        var day = new SlotGrid.Interval(date.atStartOfDay(zone).toInstant(),
            date.plusDays(1).atStartOfDay(zone).toInstant());
        var desired = List.<SlotGrid.Interval>of();
        if (court.eligible() && day.start().isBefore(day.end())) {
            var windows = calendar.hours(court.venueId(), date, calendar.hasException(court.venueId(), date)).stream()
                .map(window -> new SlotGrid.Window(window.startMinute(), window.endMinute())).toList();
            var closures = calendar.closures(court.venueId(), day.start(), day.end()).stream()
                .filter(closure -> closure.courtId() == null || closure.courtId().equals(courtId))
                .map(closure -> new SlotGrid.Interval(closure.startsAt(), closure.endsAt())).toList();
            desired = SlotGrid.cells(date, zone, slots.durationMinutes(courtId, date), windows, closures, now);
        }
        return slots.reconcile(courtId, date, day, desired, now);
    }
}
