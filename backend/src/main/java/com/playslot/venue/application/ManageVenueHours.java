package com.playslot.venue.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.playslot.availability.application.port.in.GenerateSlots;
import com.playslot.availability.application.port.in.ReservationCalendarGuard;
import com.playslot.booking.application.port.in.ActiveCourtClaims;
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
import tools.jackson.databind.ObjectMapper;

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
    private final ActiveCourtClaims claims;
    private final ReservationCalendarGuard reservations;
    private final GenerateSlots generator;
    private final ObjectMapper json;
    private final Clock clock;

    ManageVenueHours(VenueReviewCatalog catalog, VenueScheduleCatalog schedules, OnboardingStore scope,
                     CourtInventoryGates inventory, ActiveCourtClaims claims, ReservationCalendarGuard reservations,
                     GenerateSlots generator, ObjectMapper json, Clock clock) {
        this.catalog = catalog;
        this.schedules = schedules;
        this.scope = scope;
        this.inventory = inventory;
        this.claims = claims;
        this.reservations = reservations;
        this.generator = generator;
        this.json = json;
        this.clock = clock;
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
        var locked = lockForCalendarWrite(actor, venue, MANAGERS);
        var now = clock.instant();
        validateEditableDate(date, locked.zone(), now);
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
        long revision = schedules.addSchedule(venue, date, locked.zone().getId(), normalized);
        if (revision == 0) throw new Rejected(SCHEDULE_CONFLICT);
        var end = schedules.nextScheduleDate(venue, date)
            .map(next -> next.atStartOfDay(locked.zone()).toInstant()).orElse(MAX_INSTANT);
        assertPreserved(venue, locked.courts(), locked.zone(), date.atStartOfDay(locked.zone()).toInstant(), end, now);
        audit(actor, venue, "VENUE_HOURS_REVISED", Map.of("effectiveFrom", date, "revision", revision, "windows", normalized));
        return revision;
    }

    @Override
    public void setException(UUID actor, UUID venue, LocalDate date, boolean closed, List<Interval> intervals) {
        validateDate(date);
        var locked = lockForCalendarWrite(actor, venue, MANAGERS);
        var now = clock.instant();
        validateEditableDate(date, locked.zone(), now);
        var windows = exceptionWindows(date, closed, intervals);
        schedules.putException(venue, date, closed, windows);
        assertDayPreserved(venue, locked.courts(), date, locked.zone(), now);
        locked.courts().forEach(court -> generator.generate(court, date));
        audit(actor, venue, "VENUE_HOURS_EXCEPTION", Map.of("date", date, "closed", closed, "windows", windows));
    }

    @Override
    public void setCourtException(UUID actor, UUID venue, UUID court, LocalDate date, boolean closed, List<Interval> intervals) {
        validateDate(date);
        var locked = lockForCalendarWrite(actor, venue, MANAGERS);
        requireCourt(locked, court);
        var now = clock.instant();
        validateEditableDate(date, locked.zone(), now);
        var windows = exceptionWindows(date, closed, intervals);
        var previous = schedules.courtException(court, date);
        if (previous.filter(windows::equals).isPresent()) {
            return;
        }
        schedules.putCourtException(court, date, windows);
        assertDayPreserved(venue, List.of(court), date, locked.zone(), now);
        generator.generate(court, date);
        audit(actor, venue, "COURT_HOURS_EXCEPTION", Map.of("courtId", court, "date", date, "closed", closed,
            "windows", windows, "previousWindows", previous.orElse(List.of()), "previousOverride", previous.isPresent()));
    }

    @Override
    public void removeCourtException(UUID actor, UUID venue, UUID court, LocalDate date) {
        validateDate(date);
        var locked = lockForCalendarWrite(actor, venue, MANAGERS);
        requireCourt(locked, court);
        validateEditableDate(date, locked.zone(), clock.instant());
        var previous = schedules.courtException(court, date);
        if (previous.isPresent() && schedules.deleteCourtException(court, date)) {
            generator.generate(court, date);
            audit(actor, venue, "COURT_HOURS_EXCEPTION_REMOVED",
                Map.of("courtId", court, "date", date, "previousWindows", previous.get()));
        }
    }

    private static List<VenueScheduleCatalog.Window> exceptionWindows(LocalDate date, boolean closed,
                                                                     List<Interval> intervals) {
        if (closed != intervals.isEmpty()) throw new Rejected(INVALID_SCHEDULE);
        var windows = intervals.stream().map(interval -> {
            if (interval.startMinute() < 0 || interval.startMinute() >= interval.endMinute()
                || interval.endMinute() > 1440) throw new Rejected(INVALID_SCHEDULE);
            return new VenueScheduleCatalog.Window(date.getDayOfWeek().getValue(),
                interval.startMinute(), interval.endMinute());
        }).sorted(Comparator.comparingInt(VenueScheduleCatalog.Window::startMinute)).toList();
        rejectOverlap(windows);
        return windows;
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
        var locked = lockForCalendarWrite(actor, venue, OPERATORS);
        if (court != null) requireCourt(locked, court);
        var now = clock.instant();
        if (!start.isAfter(now)) throw new Rejected(INVALID_SCHEDULE);
        for (UUID affected : court == null ? locked.courts() : List.of(court)) {
            if (claims.overlapping(affected, start, end, now).stream()
                .anyMatch(claim -> claim.kind() != ActiveCourtClaims.Kind.MAINTENANCE)) {
                throw new Rejected(RESERVED_INVENTORY);
            }
        }
        UUID id = UUID.randomUUID();
        if (!schedules.addClosure(venue, new VenueScheduleCatalog.Closure(id, court, start, end, reason))) {
            throw new Rejected(SCHEDULE_CONFLICT);
        }
        var result = new Closure(id, court, start, end, reason);
        audit(actor, venue, "VENUE_MAINTENANCE_ADDED", result);
        return result;
    }

    @Override
    public void cancel(UUID actor, UUID venue, UUID closure) {
        var locked = lockForCalendarWrite(actor, venue, OPERATORS);
        var cancelled = schedules.cancelClosure(venue, closure);
        if (cancelled.isEmpty()) {
            if (!schedules.hasClosure(venue, closure)) throw new Rejected(MISSING);
            return;
        }
        var row = cancelled.get();
        var now = clock.instant();
        if (!row.endsAt().isAfter(now)) throw new Rejected(SCHEDULE_CONFLICT);
        var today = now.atZone(locked.zone()).toLocalDate();
        var first = row.startsAt().isAfter(now) ? row.startsAt().atZone(locked.zone()).toLocalDate() : today;
        var last = row.endsAt().minusNanos(1).atZone(locked.zone()).toLocalDate();
        for (var date = first; !date.isAfter(last) && date.isBefore(today.plusDays(GenerateSlots.HORIZON_DAYS));
             date = date.plusDays(1)) {
            for (UUID court : row.courtId() == null ? locked.courts() : List.of(row.courtId())) {
                generator.generate(court, date);
            }
        }
        audit(actor, venue, "VENUE_MAINTENANCE_CANCELLED", row);
    }

    private LockedCalendar lockForCalendarWrite(UUID actor, UUID venue, Set<String> roles) {
        var courts = catalog.courtIds(venue);
        inventory.lock(courts);
        var profile = scoped(actor, venue, roles, true);
        if (!courts.equals(catalog.courtIds(venue))) throw new Rejected(COURTS_CHANGED);
        return new LockedCalendar(ZoneId.of(profile.venueTimeZone()), courts);
    }

    private void audit(UUID actor, UUID venue, String action, Object details) {
        scope.auditSchedule(actor, venue, action, json.writeValueAsString(details));
    }

    private void assertDayPreserved(UUID venue, List<UUID> courts, LocalDate date, ZoneId zone, Instant now) {
        assertPreserved(venue, courts, zone, date.atStartOfDay(zone).toInstant(),
            date.plusDays(1).atStartOfDay(zone).toInstant(), now);
    }

    private void assertPreserved(UUID venue, List<UUID> courts, ZoneId zone, Instant start, Instant end, Instant now) {
        if (!reservations.preserves(venue, courts, zone, start, end, now)) throw new Rejected(RESERVED_INVENTORY);
    }

    private static void requireCourt(LockedCalendar locked, UUID court) {
        if (!locked.courts().contains(court)) throw new Rejected(MISSING);
    }

    private static void validateEditableDate(LocalDate date, ZoneId zone, Instant now) {
        if (date.isBefore(now.atZone(zone).toLocalDate())) throw new Rejected(INVALID_SCHEDULE);
    }

    private record LockedCalendar(ZoneId zone, List<UUID> courts) {}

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
