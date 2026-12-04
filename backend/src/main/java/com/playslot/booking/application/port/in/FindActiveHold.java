package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.util.UUID;

/** Looks up a customer's currently payable hold. Confirmation must recheck the database. */
public interface FindActiveHold {

    record ActiveHold(UUID bookingId, long totalPaise, String currency, Instant expiresAt) {}

    enum Failure { NOT_FOUND, NOT_PAYABLE, EXPIRED }

    final class Rejected extends RuntimeException {
        private final Failure failure;

        public Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    ActiveHold find(UUID customerId, UUID bookingId);
}
