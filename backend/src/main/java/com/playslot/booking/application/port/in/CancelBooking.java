package com.playslot.booking.application.port.in;

import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings.Booking;

public interface CancelBooking {

    enum Reason { CUSTOMER_REQUEST, VENUE_UNAVAILABLE, OTHER }

    enum Failure { INVALID_REQUEST, MISSING, BOOKING_STATE_CONFLICT, CANCELLATION_NOT_ALLOWED, IDEMPOTENCY_MISMATCH }

    record Result(Booking booking, boolean refundRequested) {}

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

    /** The pending booking was expired instead of cancelled. */
    final class HoldExpired extends RuntimeException {}

    Result cancel(UUID actorId, UUID bookingId, String key, Reason reason);
}
