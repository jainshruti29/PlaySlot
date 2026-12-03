package com.playslot.availability.application.port.in;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface GenerateSlots {

    int HORIZON_DAYS = 31;

    record Target(UUID courtId, LocalDate firstDate) {}
    record Result(int activated, int withdrawn) {}

    List<Target> targets();

    Result generate(UUID courtId, LocalDate date);
}
