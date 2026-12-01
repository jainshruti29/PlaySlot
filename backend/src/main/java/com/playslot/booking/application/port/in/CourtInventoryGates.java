package com.playslot.booking.application.port.in;

import java.util.List;
import java.util.UUID;

public interface CourtInventoryGates {
    void register(UUID courtId);
    void lock(List<UUID> courtIds);
}
