package com.playslot.booking.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ActiveCourtClaims {

    enum Kind { HELD, BOOKED, MAINTENANCE }

    record Claim(Instant startsAt, Instant endsAt, Kind kind) {}

    List<Claim> overlapping(UUID courtId, Instant from, Instant to, Instant asOf);
    Map<UUID, List<Claim>> overlapping(List<UUID> courts, Instant from, Instant to, Instant asOf);
}
