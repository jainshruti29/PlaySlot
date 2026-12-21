package com.playslot.pricing.application.port.out;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.playslot.pricing.application.port.in.PricingRules.Revision;

public interface CourtRates {

    Optional<Revision> find(UUID courtId, UUID sportId, LocalDate effectiveFrom);

    boolean insert(UUID courtId, UUID sportId, Revision revision);

    List<Revision> effective(UUID courtId, UUID sportId, LocalDate firstDate, LocalDate lastDate);
    Map<com.playslot.pricing.application.port.in.PricingRules.CourtSport, List<Revision>> effective(
        List<UUID> courts, List<UUID> sports, LocalDate firstDate, LocalDate lastDate);
}
