package com.playslot.venue.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.playslot.venue.application.port.in.VenueHours;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/partner/venues/{venueId}")
class VenueHoursController {
    private final VenueHours hours;

    VenueHoursController(VenueHours hours) { this.hours = hours; }

    @GetMapping("/hours")
    ResponseEntity<VenueHours.CalendarDay> day(Authentication principal, @PathVariable UUID venueId,
                                               @RequestParam LocalDate date) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(hours.day(actor(principal), venueId, date));
    }

    @PostMapping(path = "/hours", consumes = "application/json")
    ResponseEntity<Map<String, Long>> weekly(Authentication principal, @PathVariable UUID venueId,
                                             @Valid @RequestBody WeeklyInput input) {
        var windows = input.windows().stream()
            .map(window -> new VenueHours.Window(window.day(), window.startMinute(), window.endMinute())).toList();
        long revision = hours.setWeekly(actor(principal), venueId, input.effectiveFrom(), windows);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(Map.of("revision", revision));
    }

    @PutMapping(path = "/hours/exceptions/{date}", consumes = "application/json")
    ResponseEntity<Void> exception(Authentication principal, @PathVariable UUID venueId, @PathVariable LocalDate date,
                                   @Valid @RequestBody ExceptionInput input) {
        hours.setException(actor(principal), venueId, date, input.closed(), intervals(input));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PutMapping(path = "/courts/{courtId}/hours/exceptions/{date}", consumes = "application/json")
    ResponseEntity<Void> courtException(Authentication principal, @PathVariable UUID venueId, @PathVariable UUID courtId,
                                        @PathVariable LocalDate date, @Valid @RequestBody ExceptionInput input) {
        hours.setCourtException(actor(principal), venueId, courtId, date, input.closed(), intervals(input));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping("/courts/{courtId}/hours/exceptions/{date}")
    ResponseEntity<Void> removeCourtException(Authentication principal, @PathVariable UUID venueId,
                                              @PathVariable UUID courtId, @PathVariable LocalDate date) {
        hours.removeCourtException(actor(principal), venueId, courtId, date);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PutMapping(path = "/time-zone", consumes = "application/json")
    ResponseEntity<Void> zone(Authentication principal, @PathVariable UUID venueId, @Valid @RequestBody ZoneInput input) {
        hours.setZone(actor(principal), venueId, input.timeZone());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(path = "/closures", consumes = "application/json")
    ResponseEntity<VenueHours.Closure> close(Authentication principal, @PathVariable UUID venueId,
                                             @Valid @RequestBody ClosureInput input) {
        var closure = hours.close(actor(principal), venueId, input.courtId(), input.startsAt(), input.endsAt(),
            input.reason().strip());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(closure);
    }

    @DeleteMapping("/closures/{closureId}")
    ResponseEntity<Void> cancel(Authentication principal, @PathVariable UUID venueId, @PathVariable UUID closureId) {
        hours.cancel(actor(principal), venueId, closureId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static UUID actor(Authentication principal) { return UUID.fromString(principal.getName()); }

    private static List<VenueHours.Interval> intervals(ExceptionInput input) {
        return input.intervals().stream()
            .map(interval -> new VenueHours.Interval(interval.startMinute(), interval.endMinute())).toList();
    }

    record WeeklyInput(@NotNull LocalDate effectiveFrom, @NotNull @Size(max = 70) List<@NotNull @Valid WeeklyWindow> windows) {}
    record WeeklyWindow(@NotNull @Min(1) @Max(7) Integer day, @NotNull Integer startMinute, @NotNull Integer endMinute) {}
    record ExceptionInput(@NotNull Boolean closed, @NotNull @Size(max = 24) List<@NotNull @Valid ExceptionWindow> intervals) {}
    record ExceptionWindow(@NotNull Integer startMinute, @NotNull Integer endMinute) {}
    record ZoneInput(@NotBlank @Size(max = 64) String timeZone) {}
    record ClosureInput(UUID courtId, @NotNull Instant startsAt, @NotNull Instant endsAt,
                        @NotBlank @Size(max = 160) @Pattern(regexp = "[^\\p{Cc}\\p{Cs}]+") String reason) {}
}
