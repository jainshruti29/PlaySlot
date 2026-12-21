package com.playslot.availability.application.port.out;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.playslot.availability.application.port.in.GenerateSlots.Result;
import com.playslot.availability.domain.SlotGrid.Interval;

public interface SlotProjection {

    record StoredSlot(UUID id, Interval interval) {}

    int durationMinutes(UUID courtId, LocalDate date);

    List<StoredSlot> active(UUID courtId, Instant from, Instant to);
    Map<UUID, List<StoredSlot>> active(List<UUID> courts, Instant from, Instant to);
    Map<UUID, Integer> durations(List<UUID> courts, LocalDate date);
    List<StoredSlot> selected(UUID courtId, List<UUID> ids);
    List<StoredSlot> activeDay(UUID courtId, Interval day);

    Result reconcile(UUID courtId, LocalDate date, Interval day, List<Interval> desired,
                     List<Interval> reservations, Instant now);
}
