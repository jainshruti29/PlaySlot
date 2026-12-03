package com.playslot.pricing.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.playslot.pricing.application.port.in.PricingRules;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CourtPricingController {

    private final PricingRules pricing;

    CourtPricingController(PricingRules pricing) {
        this.pricing = pricing;
    }

    @PutMapping(path = "/api/v1/partner/venues/{venueId}/courts/{courtId}/price-rules/{sportId}/{effectiveFrom}",
        consumes = "application/json")
    ResponseEntity<PricingRules.Revision> configure(Authentication actor, @PathVariable UUID venueId,
        @PathVariable UUID courtId, @PathVariable UUID sportId,
        @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effectiveFrom,
        @Valid @RequestBody RateInput input) {
        try {
            var peaks = input.peaks() == null ? List.<PricingRules.Peak>of() : input.peaks().stream()
                .map(peak -> new PricingRules.Peak(peak.isoWeekday(), peak.startMinute(), peak.endMinute(),
                    peak.pricePaise().longValueExact())).toList();
            var revision = pricing.configure(UUID.fromString(actor.getName()), venueId, courtId, sportId, effectiveFrom,
                new PricingRules.Rates(input.durationMinutes(), input.basePaise().longValueExact(),
                    paise(input.weekdayPaise()), paise(input.weekendPaise()), peaks));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(revision);
        } catch (ArithmeticException invalidAmount) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_RULES", "Amounts must be whole paise.");
        } catch (PricingRules.Rejected rejection) {
            var status = rejection.failure() == PricingRules.Failure.REVISION_CONFLICT
                ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST;
            throw new ApiProblemException(status, rejection.failure().name(), rejection.getMessage());
        }
    }

    private static Long paise(BigDecimal amount) {
        return amount == null ? null : amount.longValueExact();
    }

    record RateInput(@NotNull Integer durationMinutes, @NotNull BigDecimal basePaise, BigDecimal weekdayPaise,
                     BigDecimal weekendPaise, @Size(max = 96) List<@NotNull @Valid PeakInput> peaks) {}

    record PeakInput(@NotNull Integer isoWeekday, @NotNull Integer startMinute, @NotNull Integer endMinute,
                     @NotNull BigDecimal pricePaise) {}
}
