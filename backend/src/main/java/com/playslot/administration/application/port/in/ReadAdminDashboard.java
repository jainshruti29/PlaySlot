package com.playslot.administration.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReadAdminDashboard {
    enum Section { SUMMARY, VENUES, BOOKINGS, PAYMENT_EXCEPTIONS }

    record Summary(Instant asOf, long users, long activeUsers, long venues, long publishedVenues, long venuesInReview,
                   long bookings, long confirmedBookings, long pendingBookings, long openPaymentFindings,
                   long captureReviewCases, long expiredHoldsAwaitingRelease, long pendingCaptureEvents,
                   long unresolvedRefunds) {}

    record Entry(UUID recordId, String label, String status, String context, Instant occurredAt, Long amountPaise) {}

    record Page(List<Entry> items, int page, int size, boolean hasNext) {}

    Summary summary(UUID actorId);

    Page page(UUID actorId, Section section, int page, int size);
}
