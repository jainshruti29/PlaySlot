package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Internal command. The caller must load the quote and policy from trusted server-side sources. */
public interface ReserveSlots {

    record Item(UUID slotId, long amountPaise, UUID pricingRevisionId) {}

    record Quote(UUID id, UUID customerId, UUID courtId, UUID sportId, Instant expiresAt,
                 List<Item> items, String cancellationPolicySnapshot) {
        public Quote {
            items = List.copyOf(items);
        }
    }

    record Hold(UUID bookingId, Instant expiresAt) {}

    enum Failure { INVALID_REQUEST, SLOT_UNAVAILABLE, QUOTE_EXPIRED, QUOTE_USED, IDEMPOTENCY_MISMATCH }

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

    Hold reserve(UUID customerId, String key, Quote quote);
}
