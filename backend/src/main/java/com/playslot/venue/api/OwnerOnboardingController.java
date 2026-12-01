package com.playslot.venue.api;

import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.playslot.shared.api.ApiProblemException;
import com.playslot.venue.application.port.in.OwnerOnboarding;
import com.playslot.venue.application.port.in.OwnerOnboarding.Application;
import com.playslot.venue.application.port.in.OwnerOnboarding.Venue;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class OwnerOnboardingController {

    private static final String KEY = "Idempotency-Key";
    private static final String REASON = "[A-Z][A-Z0-9_]{0,63}";
    private final OwnerOnboarding onboarding;

    OwnerOnboardingController(OwnerOnboarding onboarding) {
        this.onboarding = onboarding;
    }

    @PostMapping("/partner/onboarding")
    ResponseEntity<Application> apply(Authentication actor) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(onboarding.apply(id(actor)));
    }

    @GetMapping("/partner/onboarding")
    ResponseEntity<Application> myApplication(Authentication actor) {
        return privateResponse(onboarding.myApplication(id(actor)));
    }

    @PostMapping(path = "/admin/owner-applications/{applicantId}/decisions", consumes = "application/json")
    ResponseEntity<Application> reviewApplication(Authentication actor, @PathVariable UUID applicantId,
                                                   @Valid @RequestBody ApplicationReview input) {
        return privateResponse(onboarding.reviewApplication(id(actor), applicantId, input.action(), input.reasonCode()));
    }

    @PostMapping(path = "/venues", consumes = "application/json")
    ResponseEntity<Venue> create(Authentication actor, @RequestHeader(KEY) String key, @Valid @RequestBody Create input) {
        if (!Double.isFinite(input.latitude()) || Math.abs(input.latitude()) > 90
            || !Double.isFinite(input.longitude()) || Math.abs(input.longitude()) > 180
            || !ZoneId.getAvailableZoneIds().contains(input.venueTimeZone())) {
            throw invalid("Provide valid coordinates and an IANA time zone.");
        }
        List<String> amenities = input.amenities() == null ? List.of() : input.amenities().stream().sorted().distinct().toList();
        if (input.amenities() != null && amenities.size() != input.amenities().size()) {
            throw invalid("Amenity codes must be unique.");
        }
        var address = input.address();
        var draft = new OwnerOnboarding.Draft(input.name().strip(),
            new OwnerOnboarding.Address(address.line1().strip(), address.line2() == null ? null : address.line2().strip(),
                address.locality().strip(), address.region().strip(), address.postalCode().strip(), address.countryCode()),
            input.latitude(), input.longitude(), input.venueTimeZone(), amenities);
        Venue venue = onboarding.create(id(actor), draft, key(key));
        return ResponseEntity.created(URI.create("/api/v1/partner/venues/" + venue.venueId()))
            .cacheControl(CacheControl.noStore()).body(venue);
    }

    @GetMapping("/partner/venues/{venueId}")
    ResponseEntity<Venue> memberVenue(Authentication actor, @PathVariable UUID venueId) {
        return privateResponse(onboarding.memberVenue(id(actor), venueId));
    }

    @GetMapping("/admin/venues/{venueId}")
    ResponseEntity<Venue> reviewVenue(Authentication actor, @PathVariable UUID venueId) {
        return privateResponse(onboarding.reviewVenue(id(actor), venueId));
    }

    @PostMapping(path = "/partner/venues/{venueId}/lifecycle", consumes = "application/json")
    ResponseEntity<Venue> submit(Authentication actor, @PathVariable UUID venueId, @RequestHeader(KEY) String key,
                                @Valid @RequestBody Submission input) {
        return privateResponse(onboarding.submit(id(actor), venueId, input.expectedVersion(), key(key)));
    }

    @PostMapping(path = "/admin/venues/{venueId}/decisions", consumes = "application/json")
    ResponseEntity<Venue> decide(Authentication actor, @PathVariable UUID venueId, @RequestHeader(KEY) String key,
                                @Valid @RequestBody VenueReview input) {
        return privateResponse(onboarding.decide(id(actor), venueId, input.expectedVersion(), input.action(),
            input.reasonCode(), key(key)));
    }

    private static ApiProblemException invalid(String message) {
        return new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message);
    }

    private static UUID id(Authentication principal) { return UUID.fromString(principal.getName()); }

    private static String key(String value) {
        if (!value.matches("[!-~]{1,128}")) {
            throw invalid("Supply a valid idempotency key.");
        }
        return value;
    }

    private static <T> ResponseEntity<T> privateResponse(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }

    record Address(@NotBlank @Size(max = 120) String line1, @Size(max = 120) @Pattern(regexp = ".*\\S.*") String line2,
                   @NotBlank @Size(max = 80) String locality, @NotBlank @Size(max = 80) String region,
                   @NotBlank @Size(max = 20) String postalCode,
                   @NotNull @Pattern(regexp = "[A-Z]{2}") String countryCode) {}

    record Create(@NotBlank @Size(max = 120) String name, @NotNull @Valid Address address,
                  @NotNull Double latitude, @NotNull Double longitude, @NotBlank @Size(max = 64) String venueTimeZone,
                  @Size(max = 50) List<@NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}") String> amenities) {
        @JsonAnySetter public void rejectUnknown(String field, Object ignored) {
            throw new IllegalArgumentException("Unexpected venue field.");
        }
    }

    record ApplicationReview(@NotNull OwnerOnboarding.ApplicationDecision action,
                             @NotNull @Pattern(regexp = REASON) String reasonCode) {}

    record Submission(@NotNull @Pattern(regexp = "SUBMIT") String action, @NotNull @PositiveOrZero Long expectedVersion) {}

    record VenueReview(@NotNull OwnerOnboarding.Decision action, @NotNull @PositiveOrZero Long expectedVersion,
                       @NotNull @Pattern(regexp = REASON) String reasonCode) {}
}
