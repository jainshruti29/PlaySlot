package com.playslot.booking.application.port.in;

public interface ExpireBookingHolds {

    /** Releases at most one eligible hold in its own transaction. */
    boolean expireNext();
}
