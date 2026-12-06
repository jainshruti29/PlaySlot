package com.playslot.administration.application.port.in;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ReadActivityReport {
    record Totals(long bookings, long pending, long confirmed, long completed, long cancelled, long expired,
                  long bookedSlots, long bookableSlots, String grossPaise, long refunds, String refundedPaise) {}
    record Court(UUID venueId, String venueName, UUID courtId, String courtName, Totals totals) {}
    record Report(LocalDate from, LocalDate until, String timeZone, String currency, Totals totals, List<Court> courts) {}
    enum Failure { INVALID_DATES, MISSING, TOO_LARGE }
    final class Rejected extends RuntimeException {
        private final Failure failure;
        public Rejected(Failure failure) { this.failure = failure; }
        public Failure failure() { return failure; }
    }

    Report owner(UUID actorId, UUID venueId, LocalDate from, LocalDate until);
    Report admin(UUID venueId, LocalDate from, LocalDate until);
}
