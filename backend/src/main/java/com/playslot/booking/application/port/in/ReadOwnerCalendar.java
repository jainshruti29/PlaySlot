package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ReadOwnerCalendar {
    enum State { AVAILABLE, HELD, BOOKED, BLOCKED }

    record Session(UUID slotId, LocalDate date, Instant startsAt, Instant endsAt, State status, boolean canBlock) {}
    record Court(UUID courtId, String name, List<Session> sessions) {}
    record Block(UUID id, UUID courtId, Instant startsAt, Instant endsAt, String reason) {}
    record Calendar(LocalDate date, int days, String timeZone, List<Court> courts, List<Block> blocks) {}

    Calendar read(UUID actorId, UUID venueId, LocalDate date, int days);

    final class InvalidPeriod extends RuntimeException {}
}
