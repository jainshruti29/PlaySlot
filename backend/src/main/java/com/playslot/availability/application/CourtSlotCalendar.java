package com.playslot.availability.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.availability.application.port.out.SlotProjection;
import com.playslot.availability.domain.SlotGrid;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import org.springframework.stereotype.Component;

@Component
class CourtSlotCalendar {

    private final VenueScheduleCatalog calendar;
    private final SlotProjection slots;

    CourtSlotCalendar(VenueScheduleCatalog calendar, SlotProjection slots) {
        this.calendar = calendar;
        this.slots = slots;
    }

    static SlotGrid.Interval day(LocalDate date, ZoneId zone) {
        return new SlotGrid.Interval(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant());
    }

    List<SlotGrid.Interval> cells(UUID venueId, UUID courtId, LocalDate date, ZoneId zone, Instant asOf) {
        var day = day(date, zone);
        if (!day.start().isBefore(day.end())) {
            return List.of();
        }
        return cells(courtId, date, zone, asOf, schedule(venueId, date, zone));
    }

    VenueDay schedule(UUID venueId, LocalDate date, ZoneId zone) {
        var day = day(date, zone);
        return new VenueDay(calendar.hours(venueId, date, calendar.hasException(venueId, date)),
            day.start().isBefore(day.end()) ? calendar.closures(venueId, day.start(), day.end()) : List.of());
    }

    List<SlotGrid.Interval> cells(UUID courtId, LocalDate date, ZoneId zone, Instant asOf, VenueDay schedule) {
        return cells(courtId, date, zone, asOf, schedule, calendar.courtException(courtId, date),
            slots.durationMinutes(courtId, date));
    }

    List<SlotGrid.Interval> cells(UUID courtId, LocalDate date, ZoneId zone, Instant asOf, VenueDay schedule,
                                  Optional<List<VenueScheduleCatalog.Window>> exception, int duration) {
        if (!day(date, zone).start().isBefore(day(date, zone).end())) {
            return List.of();
        }
        var windows = windows(schedule.hours(), exception);
        if (windows.isEmpty()) {
            return List.of();
        }
        var closures = schedule.closures().stream()
            .filter(closure -> closure.courtId() == null || closure.courtId().equals(courtId))
            .map(closure -> new SlotGrid.Interval(closure.startsAt(), closure.endsAt())).toList();
        return SlotGrid.cells(date, zone, duration, windows, closures, asOf);
    }

    List<SlotGrid.Window> windows(UUID venueId, UUID courtId, LocalDate date) {
        return windows(calendar.hours(venueId, date, calendar.hasException(venueId, date)),
            calendar.courtException(courtId, date));
    }

    private List<SlotGrid.Window> windows(List<VenueScheduleCatalog.Window> venueHours,
                                          Optional<List<VenueScheduleCatalog.Window>> exception) {
        if (exception.isEmpty()) {
            return venueHours.stream().map(window -> new SlotGrid.Window(window.startMinute(), window.endMinute()))
                .toList();
        }
        var intersection = new ArrayList<SlotGrid.Window>();
        for (var venueWindow : venueHours) {
            for (var courtWindow : exception.get()) {
                int start = Math.max(venueWindow.startMinute(), courtWindow.startMinute());
                int end = Math.min(venueWindow.endMinute(), courtWindow.endMinute());
                if (start < end) {
                    intersection.add(new SlotGrid.Window(start, end));
                }
            }
        }
        return intersection;
    }

    record VenueDay(List<VenueScheduleCatalog.Window> hours, List<VenueScheduleCatalog.Closure> closures) {}
}
