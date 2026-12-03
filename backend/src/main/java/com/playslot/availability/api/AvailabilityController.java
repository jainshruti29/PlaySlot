package com.playslot.availability.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

import com.playslot.availability.application.port.in.FindAvailability;
import com.playslot.shared.api.ApiProblemException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AvailabilityController {

    private final FindAvailability availability;

    AvailabilityController(FindAvailability availability) {
        this.availability = availability;
    }

    @GetMapping("/api/v1/venues/{venueId}/availability")
    ResponseEntity<FindAvailability.Venue> venue(@PathVariable UUID venueId,
        @RequestParam(required = false) UUID courtId, @RequestParam(required = false) UUID sportId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(find(new FindAvailability.Query(venueId, courtId, sportId, date, null, null)));
    }

    @GetMapping("/api/v1/courts/{courtId}/slots")
    ResponseEntity<CourtWindow> court(@PathVariable UUID courtId, @RequestParam(required = false) UUID sportId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
        @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        var result = find(new FindAvailability.Query(null, courtId, sportId, date, utc(from), utc(to)));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new CourtWindow(courtId, result.venueTimeZone(), result.asOf(), result.courts().getFirst().slots()));
    }

    private FindAvailability.Venue find(FindAvailability.Query query) {
        try {
            return availability.find(query);
        } catch (FindAvailability.Rejected rejection) {
            throw switch (rejection.failure()) {
                case NOT_FOUND -> new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", rejection.getMessage());
                case INVALID_REQUEST -> new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", rejection.getMessage());
                case INVALID_WINDOW -> new ApiProblemException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "INVALID_TIME_WINDOW", rejection.getMessage());
            };
        }
    }

    private static Instant utc(String value) {
        if (value == null) {
            return null;
        }
        try {
            if (value.endsWith("Z")) {
                return Instant.parse(value);
            }
        } catch (DateTimeParseException invalid) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Use UTC timestamps ending in Z.");
        }
        throw new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Use UTC timestamps ending in Z.");
    }

    record CourtWindow(UUID courtId, String venueTimeZone, Instant asOf, List<FindAvailability.Slot> slots) {}
}
