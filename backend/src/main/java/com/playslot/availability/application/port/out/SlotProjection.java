package com.playslot.availability.application.port.out;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.in.GenerateSlots.Result;
import com.playslot.availability.domain.SlotGrid.Interval;

public interface SlotProjection {

    int durationMinutes(UUID courtId, LocalDate date);

    Result reconcile(UUID courtId, LocalDate date, Interval day, List<Interval> desired, Instant now);
}
