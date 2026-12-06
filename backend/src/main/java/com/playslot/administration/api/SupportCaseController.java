package com.playslot.administration.api;

import java.net.URI;
import java.util.UUID;
import java.util.function.Supplier;

import com.playslot.administration.application.port.in.SupportCases;
import com.playslot.administration.application.port.in.SupportCases.Case;
import com.playslot.administration.application.port.in.SupportCases.Category;
import com.playslot.administration.application.port.in.SupportCases.Entry;
import com.playslot.administration.application.port.in.SupportCases.Page;
import com.playslot.administration.application.port.in.SupportCases.Status;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class SupportCaseController {
    private static final String CUSTOMER = "/me/support-cases";
    private static final String ADMIN = "/admin/support-cases";
    private static final String KEY = "Idempotency-Key";
    private final SupportCases support;

    SupportCaseController(SupportCases support) { this.support = support; }

    @PostMapping(CUSTOMER)
    ResponseEntity<Case> create(Authentication caller, @Valid @RequestBody NewCase input, @RequestHeader(KEY) String key) {
        if ((input.category() == Category.PAYMENT) != (input.paymentId() != null)) {
            throw invalid("A payment reference is required for payment cases and reserved for that category.");
        }
        var created = execute(() -> support.create(actor(caller), new SupportCases.Create(input.bookingId(), input.paymentId(),
            input.category(), input.subject().strip(), input.description().strip()), requiredKey(key)));
        return ResponseEntity.created(URI.create("/api/v1" + CUSTOMER + "/" + created.id()))
            .cacheControl(CacheControl.noStore()).body(created);
    }

    @GetMapping(CUSTOMER)
    ResponseEntity<Page<Case>> customerList(Authentication caller, @Valid @ModelAttribute Paging paging) {
        return privateResponse(() -> support.customerList(actor(caller), paging.page(), paging.size()));
    }

    @GetMapping(ADMIN)
    ResponseEntity<Page<Case>> adminList(@Valid @ModelAttribute Paging paging) {
        return privateResponse(() -> support.adminList(paging.page(), paging.size()));
    }

    @GetMapping(CUSTOMER + "/{caseId}")
    ResponseEntity<Case> customerCase(Authentication caller, @PathVariable UUID caseId) {
        return privateResponse(() -> support.customerCase(actor(caller), caseId));
    }

    @GetMapping(ADMIN + "/{caseId}")
    ResponseEntity<Case> adminCase(@PathVariable UUID caseId) {
        return privateResponse(() -> support.adminCase(caseId));
    }

    @GetMapping(CUSTOMER + "/{caseId}/history")
    ResponseEntity<Page<Entry>> customerHistory(Authentication caller, @PathVariable UUID caseId,
                                                @Valid @ModelAttribute Paging paging) {
        return privateResponse(() -> support.customerHistory(actor(caller), caseId, paging.page(), paging.size()));
    }

    @GetMapping(ADMIN + "/{caseId}/history")
    ResponseEntity<Page<Entry>> adminHistory(@PathVariable UUID caseId, @Valid @ModelAttribute Paging paging) {
        return privateResponse(() -> support.adminHistory(caseId, paging.page(), paging.size()));
    }

    @PostMapping(CUSTOMER + "/{caseId}/comments")
    ResponseEntity<Void> customerComment(Authentication caller, @PathVariable UUID caseId,
                                          @Valid @RequestBody Comment input, @RequestHeader(KEY) String key) {
        return comment(() -> support.customerComment(actor(caller), caseId, input.message().strip(), requiredKey(key)));
    }

    @PostMapping(ADMIN + "/{caseId}/comments")
    ResponseEntity<Void> adminComment(Authentication caller, @PathVariable UUID caseId,
                                       @Valid @RequestBody Comment input, @RequestHeader(KEY) String key) {
        return comment(() -> support.adminComment(actor(caller), caseId, input.message().strip(), requiredKey(key)));
    }

    @PatchMapping(ADMIN + "/{caseId}/status")
    ResponseEntity<Case> change(Authentication caller, @PathVariable UUID caseId, @Valid @RequestBody Change input) {
        return privateResponse(() -> support.changeStatus(actor(caller), caseId, input.status(), input.expectedVersion()));
    }

    private static ResponseEntity<Void> comment(Runnable command) {
        return execute(() -> {
            command.run();
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        });
    }

    private static <T> ResponseEntity<T> privateResponse(Supplier<T> action) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(execute(action));
    }

    private static <T> T execute(Supplier<T> action) {
        try {
            return action.get();
        } catch (SupportCases.Rejected rejected) {
            throw switch (rejected.failure()) {
                case MISSING -> new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND",
                    "The requested case or booking reference was not found.");
                case CONFLICT -> new ApiProblemException(HttpStatus.CONFLICT, "SUPPORT_CASE_CONFLICT",
                    "The case revision, status or idempotency key conflicts with this request.");
            };
        }
    }

    private static String requiredKey(String key) {
        if (!key.matches("[!-~]{1,128}")) throw invalid("Supply a valid idempotency key.");
        return key;
    }

    private static UUID actor(Authentication caller) { return UUID.fromString(caller.getName()); }

    private static ApiProblemException invalid(String detail) {
        return new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", detail);
    }

    record NewCase(@NotNull UUID bookingId, UUID paymentId, @NotNull Category category,
                   @NotBlank @Size(max = 120) String subject, @NotBlank @Size(max = 2000) String description) {}
    record Comment(@NotBlank @Size(max = 2000) String message) {}
    record Change(@NotNull Status status, @NotNull @PositiveOrZero Long expectedVersion) {}
    record Paging(@Min(0) @Max(10000) Integer page, @Min(1) @Max(100) Integer size) {
        Paging {
            if (page == null) page = 0;
            if (size == null) size = 20;
        }
    }
}
