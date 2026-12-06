package com.playslot.administration.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SupportCases {
    enum Category { BOOKING, PAYMENT }
    enum Status { OPEN, IN_PROGRESS, RESOLVED, CLOSED }
    enum Failure { MISSING, CONFLICT }

    record Create(UUID bookingId, UUID paymentId, Category category, String subject, String description) {}
    record Case(UUID id, UUID bookingId, UUID paymentId, Category category, String subject, String description,
                Status status, long version, Instant createdAt, Instant updatedAt) {}
    record Entry(long id, UUID actorId, String actorRole, String eventType, String previousStatus, String newStatus,
                 String message, Instant recordedAt) {}
    record Page<T>(List<T> items, boolean hasNext) {
        public static <T> Page<T> from(List<T> rows, int limit) {
            return new Page<>(List.copyOf(rows.subList(0, Math.min(rows.size(), limit))), rows.size() > limit);
        }
    }
    final class Rejected extends RuntimeException {
        private final Failure failure;
        public Rejected(Failure failure) { this.failure = failure; }
        public Failure failure() { return failure; }
    }

    Case create(UUID actorId, Create input, String key);
    Page<Case> customerList(UUID actorId, int page, int size);
    Page<Case> adminList(int page, int size);
    Case customerCase(UUID actorId, UUID caseId);
    Case adminCase(UUID caseId);
    Page<Entry> customerHistory(UUID actorId, UUID caseId, int page, int size);
    Page<Entry> adminHistory(UUID caseId, int page, int size);
    void customerComment(UUID actorId, UUID caseId, String message, String key);
    void adminComment(UUID actorId, UUID caseId, String message, String key);
    Case changeStatus(UUID actorId, UUID caseId, Status target, long expectedVersion);
}
