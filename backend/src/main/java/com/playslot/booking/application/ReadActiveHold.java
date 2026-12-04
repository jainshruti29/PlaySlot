package com.playslot.booking.application;

import java.util.UUID;

import com.playslot.booking.application.port.in.FindActiveHold;
import com.playslot.booking.application.port.out.ReservationStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReadActiveHold implements FindActiveHold {

    private final ReservationStore store;

    ReadActiveHold(ReservationStore store) {
        this.store = store;
    }

    @Override
    @Transactional(readOnly = true)
    public ActiveHold find(UUID customerId, UUID bookingId) {
        var hold = store.customerHold(customerId, bookingId)
            .orElseThrow(() -> new Rejected(Failure.NOT_FOUND));
        if ("EXPIRED".equals(hold.status()) || ("PENDING_PAYMENT".equals(hold.status()) && hold.expired())) {
            throw new Rejected(Failure.EXPIRED);
        }
        if (!"PENDING_PAYMENT".equals(hold.status()) || !hold.activeClaim()) {
            throw new Rejected(Failure.NOT_PAYABLE);
        }
        return hold.details();
    }
}
