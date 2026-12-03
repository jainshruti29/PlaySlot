package com.playslot.availability.application;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.in.ReservationCalendarGuard;
import com.playslot.availability.domain.SlotGrid;
import com.playslot.availability.domain.SlotGrid.Interval;
import com.playslot.booking.application.port.in.ActiveCourtClaims;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class CheckReservationCalendar implements ReservationCalendarGuard {

    private final ActiveCourtClaims claims;
    private final CourtSlotCalendar calendar;

    CheckReservationCalendar(ActiveCourtClaims claims, CourtSlotCalendar calendar) {
        this.claims = claims;
        this.calendar = calendar;
    }

    @Override
    public boolean preserves(UUID venueId, List<UUID> courts, ZoneId zone, Instant from, Instant to, Instant asOf) {
        Instant remaining = later(from, asOf);
        if (!remaining.isBefore(to)) {
            return true;
        }
        for (UUID court : courts) {
            for (var claim : claims.overlapping(court, remaining, to, asOf)) {
                if (claim.kind() != ActiveCourtClaims.Kind.MAINTENANCE
                    && !open(venueId, court, zone, later(remaining, claim.startsAt()), earlier(to, claim.endsAt()))) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean open(UUID venue, UUID court, ZoneId zone, Instant from, Instant to) {
        for (Instant start = from; start.isBefore(to); ) {
            var date = start.atZone(zone).toLocalDate();
            Instant end = earlier(to, CourtSlotCalendar.day(date, zone).end());
            if (!start.isBefore(end)) {
                return false;
            }
            var required = new Interval(start, end);
            if (SlotGrid.openingIntervals(date, zone, calendar.windows(venue, court, date)).stream()
                .noneMatch(interval -> interval.contains(required))) {
                return false;
            }
            start = end;
        }
        return true;
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Instant earlier(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
