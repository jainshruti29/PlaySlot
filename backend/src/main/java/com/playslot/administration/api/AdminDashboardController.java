package com.playslot.administration.api;

import java.util.UUID;

import com.playslot.administration.application.port.in.ReadAdminDashboard;
import com.playslot.administration.application.port.in.ReadAdminDashboard.Page;
import com.playslot.administration.application.port.in.ReadAdminDashboard.Section;
import com.playslot.administration.application.port.in.ReadAdminDashboard.Summary;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/dashboard")
class AdminDashboardController {
    private final ReadAdminDashboard dashboard;

    AdminDashboardController(ReadAdminDashboard dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping
    ResponseEntity<Summary> summary(Authentication actor) {
        return privateResponse(dashboard.summary(UUID.fromString(actor.getName())));
    }

    @GetMapping("/{section}")
    ResponseEntity<Page> page(Authentication actor, @PathVariable String section,
                              @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int page,
                              @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var selected = switch (section) {
            case "venues" -> Section.VENUES;
            case "bookings" -> Section.BOOKINGS;
            case "payment-exceptions" -> Section.PAYMENT_EXCEPTIONS;
            default -> throw new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND",
                "The dashboard section was not found.");
        };
        return privateResponse(dashboard.page(UUID.fromString(actor.getName()), selected, page, size));
    }

    private static <T> ResponseEntity<T> privateResponse(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
