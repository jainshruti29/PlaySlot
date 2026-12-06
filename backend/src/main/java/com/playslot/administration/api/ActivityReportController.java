package com.playslot.administration.api;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;

import com.playslot.administration.application.port.in.ReadActivityReport;
import com.playslot.administration.application.port.in.ReadActivityReport.Report;
import com.playslot.shared.api.ApiProblemException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class ActivityReportController {
    private static final String OWNER = "/partner/venues/{venueId}/reports/activity";
    private static final String ADMIN = "/admin/reports/activity";
    private final ReadActivityReport reports;

    ActivityReportController(ReadActivityReport reports) { this.reports = reports; }

    @GetMapping(OWNER)
    ResponseEntity<Report> owner(Authentication caller, @PathVariable UUID venueId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate until) {
        return json(() -> reports.owner(UUID.fromString(caller.getName()), venueId, from, until));
    }

    @GetMapping(OWNER + ".csv")
    ResponseEntity<String> ownerCsv(Authentication caller, @PathVariable UUID venueId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate until) {
        return csv(() -> reports.owner(UUID.fromString(caller.getName()), venueId, from, until));
    }

    @GetMapping(ADMIN)
    ResponseEntity<Report> admin(@RequestParam(required = false) UUID venueId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate until) {
        return json(() -> reports.admin(venueId, from, until));
    }

    @GetMapping(ADMIN + ".csv")
    ResponseEntity<String> adminCsv(@RequestParam(required = false) UUID venueId,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate until) {
        return csv(() -> reports.admin(venueId, from, until));
    }

    private static ResponseEntity<Report> json(Supplier<Report> action) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(read(action));
    }

    private static ResponseEntity<String> csv(Supplier<Report> action) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("playslot-activity.csv").build().toString())
            .body(ActivityReportCsv.write(read(action)));
    }

    private static Report read(Supplier<Report> action) {
        try {
            return action.get();
        } catch (ReadActivityReport.Rejected rejection) {
            throw switch (rejection.failure()) {
                case MISSING -> new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Venue not found.");
                case INVALID_DATES -> new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_REPORT_PERIOD",
                    "Supply a nonempty report period of at most 93 days.");
                case TOO_LARGE -> new ApiProblemException(HttpStatus.valueOf(422), "REPORT_TOO_LARGE",
                    "Select a venue to report on more than 10,000 courts.");
            };
        }
    }
}
