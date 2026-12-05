package com.playslot.payment.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReadPaymentHistory {
    record Summary(long capturedPaise, long refundedPaise, long netPaidPaise, String currency, Instant verifiedAt) {}

    record Receipt(UUID receiptId, UUID bookingId, UUID paymentId, Instant issuedAt, Summary summary) {}

    record Entry(UUID paymentId, UUID bookingId, String status, long orderAmountPaise, String currency,
                 Instant createdAt, Receipt receipt) {}

    record Cursor(Instant asOf, Instant createdAt, UUID paymentId) {}

    record Page(List<Entry> items, Cursor nextCursor, Instant asOf) {}

    Page forCustomer(UUID actorId, Cursor cursor, int limit);

    Page forAdministrator(Cursor cursor, int limit);

    Receipt customerReceipt(UUID actorId, UUID bookingId);

    final class MissingReceipt extends RuntimeException {}
}
