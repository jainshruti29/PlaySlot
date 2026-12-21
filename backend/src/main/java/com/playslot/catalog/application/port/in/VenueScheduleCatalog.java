package com.playslot.catalog.application.port.in;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface VenueScheduleCatalog {
    record Window(int day, int startMinute, int endMinute) {}
    record Closure(UUID id, UUID courtId, Instant startsAt, Instant endsAt, String reason) {}
    record GenerationCourt(UUID courtId, UUID venueId, String timeZone, boolean eligible) {}
    record PublicVenue(UUID venueId, String timeZone) {}
    record PublicCourt(UUID courtId, List<UUID> sportIds) {}

    Optional<GenerationCourt> generationCourt(UUID courtId);
    List<GenerationCourt> generationCourts();
    Optional<PublicVenue> publicVenue(UUID venueId, UUID courtId);
    List<PublicCourt> publicCourts(UUID venueId, UUID courtId);

    long addSchedule(UUID venue, LocalDate effectiveFrom, String zone, List<Window> windows);
    Optional<LocalDate> nextScheduleDate(UUID venue, LocalDate date);
    void putException(UUID venue, LocalDate date, boolean closed, List<Window> windows);
    boolean hasException(UUID venue, LocalDate date);
    List<Window> hours(UUID venue, LocalDate date, boolean exception);
    Optional<List<Window>> courtException(UUID court, LocalDate date);
    Map<UUID, List<Window>> courtExceptions(List<UUID> courts, LocalDate date);
    void putCourtException(UUID court, LocalDate date, List<Window> windows);
    boolean deleteCourtException(UUID court, LocalDate date);
    boolean changeZone(UUID venue, String zone);
    boolean addClosure(UUID venue, Closure closure);
    List<Closure> closures(UUID venue, Instant from, Instant to);
    Optional<Closure> cancelClosure(UUID venue, UUID closure);
    boolean hasClosure(UUID venue, UUID closure);
}
