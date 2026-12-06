package com.playslot.notification.api;

import com.playslot.notification.application.port.in.ReadBusinessOutbox;
import com.playslot.notification.application.port.in.ReadBusinessOutbox.Status;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BusinessOutboxController {
    private final ReadBusinessOutbox outbox;

    BusinessOutboxController(ReadBusinessOutbox outbox) {
        this.outbox = outbox;
    }

    @GetMapping("/api/v1/admin/outbox")
    ResponseEntity<Status> status(@RequestParam(defaultValue = "9223372036854775807") @Min(1) long before,
                                  @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outbox.status(before, limit));
    }
}
