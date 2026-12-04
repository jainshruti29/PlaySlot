package com.playslot.availability.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.in.ReservationSlots;
import com.playslot.availability.application.port.out.SlotProjection;
import com.playslot.availability.domain.SlotGrid.Interval;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReadReservationSlots implements ReservationSlots {

    private final VenueScheduleCatalog catalog;
    private final CourtSlotCalendar calendar;
    private final SlotProjection slots;
    private final SlotGenerationSettings settings;

    ReadReservationSlots(VenueScheduleCatalog catalog, CourtSlotCalendar calendar, SlotProjection slots,
                         SlotGenerationSettings settings) {
        this.catalog = catalog;
        this.calendar = calendar;
        this.slots = slots;
        this.settings = settings;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Slot> eligible(UUID courtId, UUID sportId, Instant asOf, List<UUID> slotIds) {
        var venue = catalog.publicVenue(null, courtId);
        if (venue.isEmpty() || catalog.publicCourts(venue.get().venueId(), courtId).stream()
                .noneMatch(court -> court.sportIds().contains(sportId))) {
            return List.of();
        }

        var zone = ZoneId.of(venue.get().timeZone());
        var today = asOf.atZone(zone).toLocalDate();
        var horizon = today.plusDays(settings.horizonDays());
        var expectedByDate = new HashMap<LocalDate, List<Interval>>();
        return slots.selected(courtId, slotIds).stream()
            .filter(slot -> slot.interval().start().isAfter(asOf))
            .filter(slot -> {
                var date = slot.interval().start().atZone(zone).toLocalDate();
                return !date.isBefore(today) && date.isBefore(horizon)
                    && expectedByDate.computeIfAbsent(date,
                        day -> calendar.cells(venue.get().venueId(), courtId, day, zone, asOf))
                    .contains(slot.interval());
            })
            .map(slot -> new Slot(slot.id(), slot.interval().start(), slot.interval().end()))
            .toList();
    }
}
