package com.playslot.availability.application.port.in;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface FindAvailability {

    record Slot(UUID slotId, Instant startsAt, Instant endsAt, List<UUID> sportIds, int durationMinutes,
                Long pricePaise, boolean available, String status) {}

    record Court(UUID courtId, List<Slot> slots) {}

    record Venue(UUID venueId, String venueTimeZone, Instant asOf, List<Court> courts) {}

    record Query(UUID venueId, UUID courtId, UUID sportId, LocalDate date, Instant from, Instant to) {}

    enum Failure { NOT_FOUND, INVALID_REQUEST, INVALID_WINDOW }

    final class Rejected extends RuntimeException {
        private final Failure failure;

        public Rejected(Failure failure, String detail) {
            super(detail);
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    Venue find(Query query);
}
