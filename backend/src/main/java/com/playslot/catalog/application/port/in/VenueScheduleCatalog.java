package com.playslot.catalog.application.port.in;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VenueScheduleCatalog {
    record Window(int day, int startMinute, int endMinute) {}
    record Closure(UUID id, UUID courtId, Instant startsAt, Instant endsAt, String reason) {}
    record GenerationCourt(UUID courtId, UUID venueId, String timeZone, boolean eligible) {}

    Optional<GenerationCourt> generationCourt(UUID courtId);
    List<GenerationCourt> generationCourts();

    long addSchedule(UUID venue, LocalDate effectiveFrom, String zone, List<Window> windows);
    void putException(UUID venue, LocalDate date, boolean closed, List<Window> windows);
    boolean hasException(UUID venue, LocalDate date);
    List<Window> hours(UUID venue, LocalDate date, boolean exception);
    boolean changeZone(UUID venue, String zone);
    boolean addClosure(UUID venue, Closure closure);
    List<Closure> closures(UUID venue, Instant from, Instant to);
    boolean cancelClosure(UUID venue, UUID closure);
}
