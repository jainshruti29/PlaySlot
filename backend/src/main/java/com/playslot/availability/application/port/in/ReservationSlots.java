package com.playslot.availability.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Authoritative selection read under the caller's physical court gate. */
public interface ReservationSlots {

    record Slot(UUID id, Instant start, Instant end) {}

    List<Slot> eligible(UUID courtId, UUID sportId, Instant asOf, List<UUID> slotIds);
}
