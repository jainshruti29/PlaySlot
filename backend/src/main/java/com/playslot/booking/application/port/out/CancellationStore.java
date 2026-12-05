package com.playslot.booking.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.CancelBooking.Reason;
import com.playslot.booking.application.port.in.CancelBooking.Result;

public interface CancellationStore {

    record Target(UUID id, UUID customerId, UUID venueId, UUID courtId, String channel, String status,
                  Instant startsAt, Instant holdExpiresAt, Integer cutoffHours, Boolean customerAllowed, int refundBasisPoints) {}

    record Receipt(byte[] fingerprint, Result result) {}

    Optional<Target> find(UUID bookingId);

    Optional<Receipt> receipt(UUID actorId, UUID bookingId, String key);

    void cancel(Target target, UUID actorId, boolean customer, Reason reason, Instant now,
                Instant customerCutoff, boolean refundRequired);

    void saveReceipt(UUID actorId, UUID bookingId, String key, byte[] fingerprint, Result result);
}
