package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ActiveCourtClaims {

    record Claim(Instant startsAt, Instant endsAt) {}

    List<Claim> overlapping(UUID courtId, Instant from, Instant to, Instant asOf);
}
