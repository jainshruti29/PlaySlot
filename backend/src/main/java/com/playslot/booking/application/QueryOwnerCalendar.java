package com.playslot.booking.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.in.ReadOwnerCalendar;
import com.playslot.booking.application.port.out.OwnerDashboardStore;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import com.playslot.venue.application.port.in.VenueBookingAccess;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class QueryOwnerCalendar implements ReadOwnerCalendar {
    private final OwnerDashboardStore store;
    private final VenueScheduleCatalog schedules;
    private final VenueBookingAccess access;
    private final Clock clock;

    QueryOwnerCalendar(OwnerDashboardStore store, VenueScheduleCatalog schedules, VenueBookingAccess access,
                       Clock clock) {
        this.store = store;
        this.schedules = schedules;
        this.access = access;
        this.clock = clock;
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actorId)")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Calendar read(UUID actorId, UUID venueId, LocalDate date, int days) {
        if ((days != 1 && days != 7) || date.getYear() < 1900 || date.getYear() >= 9999) {
            throw new InvalidPeriod();
        }
        if (!access.canReadOwnerDashboard(actorId, venueId)) throw new ReadBookings.Missing();
        var zone = store.timeZone(venueId).orElseThrow(ReadBookings.Missing::new);
        var from = date.atStartOfDay(zone).toInstant();
        var until = date.plusDays(days).atStartOfDay(zone).toInstant();
        var now = clock.instant();
        var blocks = schedules.closures(venueId, from, until).stream()
            .map(row -> new Block(row.id(), row.courtId(), row.startsAt(), row.endsAt(), row.reason())).toList();
        var courts = new LinkedHashMap<UUID, Court>();
        for (var row : store.calendarSlots(venueId, from, until, now)) {
            var court = courts.computeIfAbsent(row.courtId(), id -> new Court(id, row.name(), new ArrayList<>()));
            if (row.slotId() == null) continue;
            State state = row.claimState();
            if (state == null && blocks.stream().anyMatch(block ->
                    (block.courtId() == null || block.courtId().equals(row.courtId()))
                    && row.startsAt().isBefore(block.endsAt()) && row.endsAt().isAfter(block.startsAt()))) {
                state = State.BLOCKED;
            }
            if (state == null && !row.active()) continue;
            var localDay = row.startsAt().atZone(zone).toLocalDate();
            court.sessions().add(new Session(row.slotId(), localDay.isBefore(date) ? date : localDay, row.startsAt(),
                row.endsAt(), state == null ? State.AVAILABLE : state, state == null && row.startsAt().isAfter(now)));
        }
        return new Calendar(date, days, zone.getId(), List.copyOf(courts.values()), blocks);
    }
}
