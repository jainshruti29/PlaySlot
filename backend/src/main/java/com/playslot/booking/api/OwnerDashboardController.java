package com.playslot.booking.api;

import java.util.UUID;

import com.playslot.booking.application.port.in.ReadOwnerDashboard;
import com.playslot.booking.application.port.in.ReadOwnerDashboard.Dashboard;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OwnerDashboardController {
    private final ReadOwnerDashboard dashboard;

    OwnerDashboardController(ReadOwnerDashboard dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping("/api/v1/partner/venues/{venueId}/dashboard")
    ResponseEntity<Dashboard> read(Authentication actor, @PathVariable UUID venueId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(dashboard.read(UUID.fromString(actor.getName()), venueId));
    }
}
