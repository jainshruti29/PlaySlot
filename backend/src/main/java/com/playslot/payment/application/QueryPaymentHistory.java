package com.playslot.payment.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.in.ReadPaymentHistory;
import com.playslot.payment.application.port.out.PaymentHistoryStore;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class QueryPaymentHistory implements ReadPaymentHistory {
    private final PaymentHistoryStore store;

    QueryPaymentHistory(PaymentHistoryStore store) {
        this.store = store;
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    public Page forCustomer(UUID actorId, Cursor cursor, int limit) {
        Instant asOf = cursor == null ? store.databaseTime() : cursor.asOf();
        return page(store.customerHistory(actorId, cursor, asOf, limit + 1), limit, asOf);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public Page forAdministrator(Cursor cursor, int limit) {
        Instant asOf = cursor == null ? store.databaseTime() : cursor.asOf();
        return page(store.administratorHistory(cursor, asOf, limit + 1), limit, asOf);
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    public Receipt customerReceipt(UUID actorId, UUID bookingId) {
        return store.customerBookingPayment(actorId, bookingId).flatMap(entry -> Optional.ofNullable(entry.receipt()))
            .orElseThrow(MissingReceipt::new);
    }

    private static Page page(List<Entry> entries, int limit, Instant asOf) {
        if (entries.size() <= limit) return new Page(entries, null, asOf);
        var last = entries.get(limit - 1);
        return new Page(entries.subList(0, limit), new Cursor(asOf, last.createdAt(), last.paymentId()), asOf);
    }
}
