package com.playslot.booking.application;

import com.playslot.booking.application.port.in.ExpireBookingHolds;
import com.playslot.booking.application.port.out.ReservationStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ExpireDueBookingHolds implements ExpireBookingHolds {

    private final ReservationStore store;

    ExpireDueBookingHolds(ReservationStore store) {
        this.store = store;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expireNext() {
        return store.lockNextExpiredHold()
            .map(bookingId -> store.expireLockedHold(bookingId, store.databaseTime()))
            .orElse(false);
    }
}
