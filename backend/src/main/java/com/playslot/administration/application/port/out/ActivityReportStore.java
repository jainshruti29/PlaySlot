package com.playslot.administration.application.port.out;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.administration.application.port.in.ReadActivityReport.Court;

public interface ActivityReportStore {
    Optional<ZoneId> venueZone(UUID venueId);
    List<Court> rows(UUID venueId, Instant from, Instant until, int limit);
}
