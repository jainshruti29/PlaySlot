package com.playslot.booking.api;

import java.time.LocalDate;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadOwnerCalendar;
import com.playslot.booking.application.port.in.ReadOwnerDashboard;
import com.playslot.booking.application.port.in.ReadOwnerDashboard.Dashboard;
import com.playslot.shared.api.ApiProblemException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
class OwnerDashboardController {
    private final ReadOwnerDashboard dashboard;
    private final ReadOwnerCalendar calendar;

    OwnerDashboardController(ReadOwnerDashboard dashboard, ReadOwnerCalendar calendar) {
        this.dashboard = dashboard;
        this.calendar = calendar;
    }

    @GetMapping("/api/v1/partner/venues/{venueId}/dashboard")
    ResponseEntity<Dashboard> read(Authentication actor, @PathVariable UUID venueId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(dashboard.read(UUID.fromString(actor.getName()), venueId));
    }

    @GetMapping("/api/v1/partner/venues/{venueId}/calendar")
    ResponseEntity<ReadOwnerCalendar.Calendar> calendar(Authentication actor, @PathVariable UUID venueId,
                                                         @RequestParam LocalDate date,
                                                         @RequestParam(defaultValue = "1") int days) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendar.read(UUID.fromString(actor.getName()), venueId, date, days));
        } catch (ReadOwnerCalendar.InvalidPeriod invalid) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_CALENDAR_PERIOD",
                "Use a supported calendar date and a period of 1 or 7 days.");
        }
    }
}
