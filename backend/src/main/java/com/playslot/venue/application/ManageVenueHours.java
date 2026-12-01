package com.playslot.venue.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.catalog.application.port.in.VenueReviewCatalog;
import com.playslot.catalog.application.port.in.VenueScheduleCatalog;
import com.playslot.venue.application.port.in.OwnerOnboarding.Rejected;
import com.playslot.venue.application.port.in.VenueHours;
import com.playslot.venue.application.port.out.OnboardingStore;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.playslot.venue.application.port.in.OwnerOnboarding.Failure.*;

@Service
@Transactional
@PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actor)")
class ManageVenueHours implements VenueHours {
    private static final Set<String> MANAGERS = Set.of("OWNER", "MANAGER");
    private static final Set<String> OPERATORS = Set.of("OWNER", "MANAGER", "OPERATOR");
    private static final Instant MIN_INSTANT = Instant.parse("1900-01-01T00:00:00Z");
    private static final Instant MAX_INSTANT = Instant.parse("9999-12-31T23:59:59Z");

    private final VenueReviewCatalog catalog;
    private final VenueScheduleCatalog schedules;
    private final OnboardingStore scope;
    private final CourtInventoryGates inventory;

    ManageVenueHours(VenueReviewCatalog catalog, VenueScheduleCatalog schedules, OnboardingStore scope,
                     CourtInventoryGates inventory) {
        this.catalog = catalog;
        this.schedules = schedules;
        this.scope = scope;
        this.inventory = inventory;
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public CalendarDay day(UUID actor, UUID venue, LocalDate date) {
        validateDate(date);
        var profile = scoped(actor, venue, OPERATORS, false);
        var zone = ZoneId.of(profile.venueTimeZone());
        boolean exception = schedules.hasException(venue, date);
        var hours = schedules.hours(venue, date, exception).stream()
            .map(window -> new Interval(window.startMinute(), window.endMinute())).toList();
        var closures = schedules.closures(venue, date.atStartOfDay(zone).toInstant(),
            date.plusDays(1).atStartOfDay(zone).toInstant()).stream()
            .map(row -> new Closure(row.id(), row.courtId(), row.startsAt(), row.endsAt(), row.reason())).toList();
        return new CalendarDay(date, zone.getId(), exception, hours, closures);
    }

    @Override
    public long setWeekly(UUID actor, UUID venue, LocalDate date, List<Window> windows) {
        validateDate(date);
        var profile = lockForCalendarWrite(actor, venue, MANAGERS);
        var normalized = new ArrayList<VenueScheduleCatalog.Window>();
        for (Window window : windows) {
            int start = window.startMinute();
            int end = window.endMinute();
            if (window.day() < 1 || window.day() > 7 || start < 0 || start >= 1440
                || end < 0 || end > 1440 || end == start) {
                throw new Rejected(INVALID_SCHEDULE);
            }
            if (end > start) {
                normalized.add(new VenueScheduleCatalog.Window(window.day(), start, end));
            } else {
                normalized.add(new VenueScheduleCatalog.Window(window.day(), start, 1440));
                if (end > 0) normalized.add(new VenueScheduleCatalog.Window(window.day() % 7 + 1, 0, end));
            }
        }
        rejectOverlap(normalized);
        long revision = schedules.addSchedule(venue, date, profile.venueTimeZone(), normalized);
        if (revision == 0) throw new Rejected(SCHEDULE_CONFLICT);
        scope.audit(actor, null, venue, "VENUE_HOURS_REVISED", null);
        return revision;
    }

    @Override
    public void setException(UUID actor, UUID venue, LocalDate date, boolean closed, List<Interval> intervals) {
        validateDate(date);
        lockForCalendarWrite(actor, venue, MANAGERS);
        if (closed != intervals.isEmpty()) throw new Rejected(INVALID_SCHEDULE);
        var windows = intervals.stream().map(interval -> {
            if (interval.startMinute() < 0 || interval.startMinute() >= interval.endMinute()
                || interval.endMinute() > 1440) throw new Rejected(INVALID_SCHEDULE);
            return new VenueScheduleCatalog.Window(date.getDayOfWeek().getValue(),
                interval.startMinute(), interval.endMinute());
        }).toList();
        rejectOverlap(windows);
        schedules.putException(venue, date, closed, windows);
        scope.audit(actor, null, venue, "VENUE_HOURS_EXCEPTION", null);
    }

    @Override
    public void setZone(UUID actor, UUID venue, String zone) {
        if (!ZoneId.getAvailableZoneIds().contains(zone)) throw new Rejected(INVALID_SCHEDULE);
        var profile = scoped(actor, venue, Set.of("OWNER"), true);
        if (zone.equals(profile.venueTimeZone())) return;
        if (!schedules.changeZone(venue, zone)) throw new Rejected(SCHEDULE_CONFLICT);
        scope.audit(actor, null, venue, "VENUE_TIME_ZONE_CHANGED", null);
    }

    @Override
    public Closure close(UUID actor, UUID venue, UUID court, Instant start, Instant end, String reason) {
        if (start.isBefore(MIN_INSTANT) || end.isAfter(MAX_INSTANT) || !end.isAfter(start)
            || start.getNano() % 1000 != 0 || end.getNano() % 1000 != 0) throw new Rejected(INVALID_SCHEDULE);
        lockForCalendarWrite(actor, venue, OPERATORS);
        if (court != null) catalog.court(venue, court).orElseThrow(() -> new Rejected(MISSING));
        UUID id = UUID.randomUUID();
        if (!schedules.addClosure(venue, new VenueScheduleCatalog.Closure(id, court, start, end, reason))) {
            throw new Rejected(SCHEDULE_CONFLICT);
        }
        scope.audit(actor, null, venue, "VENUE_MAINTENANCE_ADDED", null);
        return new Closure(id, court, start, end, reason);
    }

    @Override
    public void cancel(UUID actor, UUID venue, UUID closure) {
        lockForCalendarWrite(actor, venue, OPERATORS);
        if (!schedules.cancelClosure(venue, closure)) throw new Rejected(MISSING);
        scope.audit(actor, null, venue, "VENUE_MAINTENANCE_CANCELLED", null);
    }

    private VenueReviewCatalog.Venue lockForCalendarWrite(UUID actor, UUID venue, Set<String> roles) {
        var courts = catalog.courtIds(venue);
        inventory.lock(courts);
        var profile = scoped(actor, venue, roles, true);
        if (!courts.equals(catalog.courtIds(venue))) throw new Rejected(COURTS_CHANGED);
        return profile;
    }

    private VenueReviewCatalog.Venue scoped(UUID actor, UUID venue, Set<String> roles, boolean lock) {
        var profile = catalog.find(venue, lock).orElseThrow(() -> new Rejected(MISSING));
        String membership = scope.membership(venue, actor).orElseThrow(() -> new Rejected(MISSING));
        if (!roles.contains(membership)) throw new Rejected(FORBIDDEN);
        return profile;
    }

    private static void validateDate(LocalDate date) {
        if (date.getYear() < 1900 || date.getYear() > 9999) throw new Rejected(INVALID_SCHEDULE);
    }

    private static void rejectOverlap(List<VenueScheduleCatalog.Window> source) {
        int day = 0;
        int end = 0;
        for (var window : source.stream().sorted(Comparator.comparingInt(VenueScheduleCatalog.Window::day)
            .thenComparingInt(VenueScheduleCatalog.Window::startMinute)).toList()) {
            if (window.day() == day && window.startMinute() < end) throw new Rejected(INVALID_SCHEDULE);
            day = window.day();
            end = window.endMinute();
        }
    }
}
