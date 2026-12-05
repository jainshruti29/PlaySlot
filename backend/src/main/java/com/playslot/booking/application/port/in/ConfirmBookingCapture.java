package com.playslot.booking.application.port.in;

import java.util.UUID;

/** Internal port for server-verified captures. Call lock before acquiring payment write locks. */
public interface ConfirmBookingCapture {

    enum Outcome { APPLIED, REPLAY, HOLD_UNAVAILABLE, EXTRA_CAPTURE, AMOUNT_MISMATCH }

    void lock(UUID bookingId);

    Outcome apply(UUID bookingId, UUID attemptId, long amountPaise, String currency);
}
