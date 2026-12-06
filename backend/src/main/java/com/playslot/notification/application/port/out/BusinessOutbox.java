package com.playslot.notification.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.playslot.notification.application.port.in.ReadBusinessOutbox.Failure;

public interface BusinessOutbox {
    record Claim(UUID id, UUID token, int attempts) {}

    record Counts(long pending, long failed, Instant oldestPendingAt) {}

    List<Claim> claimDue();

    void publish(Claim claim);

    boolean recordFailure(Claim claim, String errorCode, boolean terminal);

    Counts counts();

    List<Failure> failures(long before, int limit);
}
