package com.playslot.availability.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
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
        var windows = windows(venueId, courtId, date);
        if (windows.isEmpty()) {
            return List.of();
        }
        var closures = calendar.closures(venueId, day.start(), day.end()).stream()
            .filter(closure -> closure.courtId() == null || closure.courtId().equals(courtId))
            .map(closure -> new SlotGrid.Interval(closure.startsAt(), closure.endsAt())).toList();
        return SlotGrid.cells(date, zone, slots.durationMinutes(courtId, date), windows, closures, asOf);
    }

    List<SlotGrid.Window> windows(UUID venueId, UUID courtId, LocalDate date) {
        var venueHours = calendar.hours(venueId, date, calendar.hasException(venueId, date));
        var exception = calendar.courtException(courtId, date);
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
}
