package com.playslot.venue.api;

import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.playslot.shared.api.ApiProblemException;
import com.playslot.venue.application.port.in.OwnerOnboarding;
import com.playslot.venue.application.port.in.OwnerOnboarding.Application;
import com.playslot.venue.application.port.in.OwnerOnboarding.Venue;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class OwnerOnboardingController {

    private static final String KEY = "Idempotency-Key";
    private static final String REASON = "[A-Z][A-Z0-9_]{0,63}";
    private static final String TEXT = "[^\\p{Cc}\\p{Cs}]+";
    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());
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
        coordinates(input.latitude(), input.longitude());
        if (!ZoneId.getAvailableZoneIds().contains(input.venueTimeZone())) {
            throw invalid("Provide an IANA time zone.");
        }
        var draft = new OwnerOnboarding.Draft(input.name().strip(), address(input.address()),
            input.latitude(), input.longitude(), input.venueTimeZone(),
            input.amenities() == null ? List.of() : amenities(input.amenities()));
        Venue venue = onboarding.create(id(actor), draft, key(key));
        return ResponseEntity.created(URI.create("/api/v1/partner/venues/" + venue.venueId()))
            .cacheControl(CacheControl.noStore()).body(venue);
    }

    @GetMapping("/venues/{venueId}")
    ResponseEntity<OwnerOnboarding.PublicVenue> publicVenue(@PathVariable UUID venueId) {
        return privateResponse(onboarding.publicVenue(venueId));
    }

    @PatchMapping(path = "/venues/{venueId}", consumes = "application/json")
    ResponseEntity<Venue> edit(Authentication actor, @PathVariable UUID venueId, @RequestHeader(KEY) String key,
                              @Valid @RequestBody Update input) {
        coordinates(input.latitude(), input.longitude());
        if (input.name() == null && input.address() == null && input.latitude() == null && input.amenities() == null) {
            throw invalid("Supply at least one venue field to update.");
        }
        var update = new OwnerOnboarding.Edit(input.name() == null ? null : input.name().strip(),
            input.address() == null ? null : address(input.address()), input.latitude(), input.longitude(),
            input.amenities() == null ? null : amenities(input.amenities()));
        return privateResponse(onboarding.edit(id(actor), venueId, input.expectedVersion(), update, key(key)));
    }

    @PostMapping(path = "/venues/{venueId}/courts", consumes = "application/json")
    ResponseEntity<OwnerOnboarding.Court> createCourt(Authentication actor, @PathVariable UUID venueId,
                                                      @RequestHeader(KEY) String key, @Valid @RequestBody CourtInput input) {
        if (input.status() == CourtStatus.RETIRED) {
            throw invalid("Create the resource as active or inactive.");
        }
        var details = courtDetails(input.name(), input.sportIds(), input.status(), input.resourceType(),
            input.surface(), input.capacity(), input.indoor());
        var court = onboarding.createCourt(id(actor), venueId, details, key(key));
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(court);
    }

    @GetMapping("/partner/venues/{venueId}/courts")
    ResponseEntity<List<OwnerOnboarding.Court>> courts(Authentication actor, @PathVariable UUID venueId) {
        return privateResponse(onboarding.courts(id(actor), venueId));
    }

    @PatchMapping(path = "/venues/{venueId}/courts/{courtId}", consumes = "application/json")
    ResponseEntity<OwnerOnboarding.Court> editCourt(Authentication actor, @PathVariable UUID venueId,
        @PathVariable UUID courtId, @RequestHeader(KEY) String key, @Valid @RequestBody CourtUpdate input) {
        var details = courtDetails(input.name(), input.sportIds(), input.status(), input.resourceType(),
            input.surface(), input.capacity(), input.indoor());
        if (details.name() == null && details.sportIds() == null && details.status() == null
            && details.resourceType() == null && details.surface() == null && details.capacity() == null
            && details.indoor() == null) {
            throw invalid("Supply at least one court field to update.");
        }
        return privateResponse(onboarding.editCourt(id(actor), venueId, courtId, input.expectedVersion(), details, key(key)));
    }

    private static OwnerOnboarding.CourtDetails courtDetails(String name, List<UUID> sportIds, CourtStatus status,
        ResourceType resourceType, String surface, Integer capacity, Boolean indoor) {
        if ((name != null && name.isBlank()) || (surface != null && surface.isBlank())) {
            throw invalid("Court name and surface must contain text when supplied.");
        }
        var sorted = sportIds == null ? null : sportIds.stream().distinct().sorted().toList();
        if (sorted != null && sorted.size() != sportIds.size()) {
            throw invalid("Sport IDs must be unique.");
        }
        return new OwnerOnboarding.CourtDetails(name == null ? null : name.strip(), sorted,
            status == null ? null : status.name(), resourceType == null ? null : resourceType.name(),
            surface == null ? null : surface.strip(), capacity, indoor);
    }

    @GetMapping("/partner/venues/{venueId}")
    ResponseEntity<Venue> memberVenue(Authentication actor, @PathVariable UUID venueId) {
        return privateResponse(onboarding.memberVenue(id(actor), venueId));
    }

    @GetMapping("/partner/venues")
    ResponseEntity<List<OwnerOnboarding.Summary>> memberVenues(Authentication actor) {
        return privateResponse(onboarding.memberVenues(id(actor)));
    }

    @GetMapping("/partner/venue-options")
    ResponseEntity<OwnerOnboarding.Options> options(Authentication actor) {
        return privateResponse(onboarding.options(id(actor)));
    }

    @GetMapping("/admin/venues/{venueId}")
    ResponseEntity<Venue> reviewVenue(Authentication actor, @PathVariable UUID venueId) {
        return privateResponse(onboarding.reviewVenue(id(actor), venueId));
    }

    @GetMapping("/admin/venues/{venueId}/review-history")
    ResponseEntity<OwnerOnboarding.ReviewHistory> reviewHistory(Authentication actor, @PathVariable UUID venueId,
        @RequestParam(defaultValue = "9223372036854775807") @Min(1) long before,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return privateResponse(onboarding.reviewHistory(id(actor), venueId, before, limit));
    }

    @PostMapping(path = "/partner/venues/{venueId}/lifecycle", consumes = "application/json")
    ResponseEntity<Venue> lifecycle(Authentication actor, @PathVariable UUID venueId, @RequestHeader(KEY) String key,
                                   @Valid @RequestBody LifecycleInput input) {
        return privateResponse(onboarding.lifecycle(id(actor), venueId, input.action(), input.expectedVersion(), key(key)));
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

    private static OwnerOnboarding.Address address(Address input) {
        String postal = input.postalCode().strip();
        if (!COUNTRIES.contains(input.countryCode()) || ("IN".equals(input.countryCode()) && !postal.matches("[1-9][0-9]{5}"))) {
            throw invalid("Provide a valid country and postal code.");
        }
        if (input.line2() != null && input.line2().isBlank()) {
            throw invalid("Address line 2 must contain text when supplied.");
        }
        return new OwnerOnboarding.Address(input.line1().strip(), input.line2() == null ? null : input.line2().strip(),
            input.locality().strip(), input.region().strip(), postal, input.countryCode());
    }

    private static void coordinates(Double latitude, Double longitude) {
        if ((latitude == null) != (longitude == null) || (latitude != null &&
            (!Double.isFinite(latitude) || Math.abs(latitude) > 90 || !Double.isFinite(longitude) || Math.abs(longitude) > 180))) {
            throw invalid("Provide valid latitude and longitude together.");
        }
    }

    private static List<String> amenities(List<String> values) {
        var sorted = values.stream().sorted().distinct().toList();
        if (sorted.size() != values.size()) {
            throw invalid("Amenity codes must be unique.");
        }
        return sorted;
    }

    private static UUID id(Authentication principal) { return UUID.fromString(principal.getName()); }

    static String key(String value) {
        if (!value.matches("[!-~]{1,128}")) {
            throw invalid("Supply a valid idempotency key.");
        }
        return value;
    }

    private static <T> ResponseEntity<T> privateResponse(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }

    record Address(@NotBlank @Size(max = 120) @Pattern(regexp = TEXT) String line1,
                   @Size(max = 120) @Pattern(regexp = TEXT) String line2,
                   @NotBlank @Size(max = 80) @Pattern(regexp = TEXT) String locality,
                   @NotBlank @Size(max = 80) @Pattern(regexp = TEXT) String region,
                   @NotBlank @Size(max = 20) @Pattern(regexp = TEXT) String postalCode,
                   @NotNull @Pattern(regexp = "[A-Z]{2}") String countryCode) {}

    record Create(@NotBlank @Size(max = 120) @Pattern(regexp = TEXT) String name, @NotNull @Valid Address address,
                  @NotNull Double latitude, @NotNull Double longitude, @NotBlank @Size(max = 64) String venueTimeZone,
                  @Size(max = 50) List<@NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}") String> amenities) {
        @JsonAnySetter public void rejectUnknown(String field, Object ignored) {
            throw new IllegalArgumentException("Unexpected venue field.");
        }
    }

    record ApplicationReview(@NotNull OwnerOnboarding.ApplicationDecision action,
                             @NotNull @Pattern(regexp = REASON) String reasonCode) {}

    record LifecycleInput(@NotNull OwnerOnboarding.Lifecycle action, @NotNull @PositiveOrZero Long expectedVersion) {}

    record Update(@NotNull @PositiveOrZero Long expectedVersion, @Size(max = 120) @Pattern(regexp = TEXT) String name,
                  @Valid Address address, Double latitude, Double longitude,
                  @Size(max = 50) List<@NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}") String> amenities) {
        Update { if (name != null) name = name.strip(); }
        @JsonAnySetter public void rejectUnknown(String field, Object ignored) {
            throw new IllegalArgumentException("Unexpected venue field.");
        }
    }

    enum ResourceType { COURT, TURF }
    enum CourtStatus { ACTIVE, INACTIVE, RETIRED }

    record CourtInput(@NotBlank @Size(max = 120) @Pattern(regexp = TEXT) String name,
                      @NotNull @Size(min = 1, max = 50) List<@NotNull UUID> sportIds, CourtStatus status,
                      ResourceType resourceType, @Size(max = 80) @Pattern(regexp = TEXT) String surface,
                      @Min(1) @Max(10000) Integer capacity, Boolean indoor) {
        @JsonAnySetter public void rejectUnknown(String field, Object ignored) {
            throw new IllegalArgumentException("Unexpected court field.");
        }
    }

    record CourtUpdate(@NotNull @PositiveOrZero Long expectedVersion, @Size(max = 120) @Pattern(regexp = TEXT) String name,
                       @Size(min = 1, max = 50) List<@NotNull UUID> sportIds, CourtStatus status,
                       ResourceType resourceType, @Size(max = 80) @Pattern(regexp = TEXT) String surface,
                       @Min(1) @Max(10000) Integer capacity, Boolean indoor) {
        @JsonAnySetter public void rejectUnknown(String field, Object ignored) {
            throw new IllegalArgumentException("Unexpected court field.");
        }
    }

    record VenueReview(@NotNull OwnerOnboarding.Decision action, @NotNull @PositiveOrZero Long expectedVersion,
                       @NotNull @Pattern(regexp = REASON) String reasonCode) {}
}
