package com.playslot.search.api;

import java.util.List;
import java.util.UUID;

import com.playslot.search.application.port.in.NearbyVenues;
import com.playslot.shared.api.ApiProblemException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CustomerDiscoveryController {

    private final NearbyVenues venues;

    CustomerDiscoveryController(NearbyVenues venues) {
        this.venues = venues;
    }

    @GetMapping("/api/v1/discovery/venues")
    ResponseEntity<Results> nearby(
        @RequestParam double latitude,
        @RequestParam double longitude,
        @RequestParam(defaultValue = "10000") int radiusMeters,
        @RequestParam(required = false) UUID sportId
    ) {
        NearbyVenues.Query query;
        try {
            query = new NearbyVenues.Query(latitude, longitude, radiusMeters, sportId, 20, null);
        } catch (IllegalArgumentException e) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", e.getMessage());
        }
        var page = venues.find(query);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new Results(page.items(), page.nextPosition() != null));
    }

    record Results(List<NearbyVenues.Venue> items, boolean hasMore) {}
}
