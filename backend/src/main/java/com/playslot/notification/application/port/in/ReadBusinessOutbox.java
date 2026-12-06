package com.playslot.notification.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReadBusinessOutbox {
    record Failure(long sequence, UUID eventId, String eventType, UUID bookingId, int attempts,
                   Instant occurredAt, String errorCode) {}

    record Status(long pending, long failed, Instant oldestPendingAt, List<Failure> failures, Long nextBefore) {}

    Status status(long before, int limit);
}
