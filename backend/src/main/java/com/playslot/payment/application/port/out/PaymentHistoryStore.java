package com.playslot.payment.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.in.ReadPaymentHistory.Cursor;
import com.playslot.payment.application.port.in.ReadPaymentHistory.Entry;

public interface PaymentHistoryStore {
    Instant databaseTime();

    List<Entry> customerHistory(UUID customerId, Cursor cursor, Instant asOf, int limit);

    List<Entry> administratorHistory(Cursor cursor, Instant asOf, int limit);

    Optional<Entry> customerBookingPayment(UUID customerId, UUID bookingId);
}
