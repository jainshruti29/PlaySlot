package com.playslot.venue.application.port.in;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface VenueHours {
    record Window(int day, int startMinute, int endMinute) {}
    record Interval(int startMinute, int endMinute) {}
    record CalendarDay(LocalDate date, String timeZone, boolean exception, List<Interval> hours, List<Closure> closures) {}
    record Closure(UUID id, UUID courtId, Instant startsAt, Instant endsAt, String reason) {}

    CalendarDay day(UUID actor, UUID venue, LocalDate date);
    long setWeekly(UUID actor, UUID venue, LocalDate date, List<Window> windows);
    void setException(UUID actor, UUID venue, LocalDate date, boolean closed, List<Interval> intervals);
    void setCourtException(UUID actor, UUID venue, UUID court, LocalDate date, boolean closed, List<Interval> intervals);
    void removeCourtException(UUID actor, UUID venue, UUID court, LocalDate date);
    void setZone(UUID actor, UUID venue, String zone);
    Closure close(UUID actor, UUID venue, UUID court, Instant start, Instant end, String reason);
    void cancel(UUID actor, UUID venue, UUID closure);
}
