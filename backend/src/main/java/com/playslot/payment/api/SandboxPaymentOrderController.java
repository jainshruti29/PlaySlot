package com.playslot.payment.api;

import java.net.URI;
import java.util.UUID;
import com.playslot.payment.application.port.in.SandboxPaymentOrders;
import com.playslot.shared.api.ApiProblemException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bookings/{bookingId}/payment-orders")
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class SandboxPaymentOrderController {
    private final SandboxPaymentOrders orders;

    SandboxPaymentOrderController(SandboxPaymentOrders orders) {
        this.orders = orders;
    }

    @PostMapping
    ResponseEntity<SandboxPaymentOrders.View> request(Authentication principal, @PathVariable UUID bookingId,
                                                       @RequestHeader("Idempotency-Key") String key) {
        try {
            var view = orders.request(UUID.fromString(principal.getName()), bookingId, key);
            return ResponseEntity.accepted()
                .location(URI.create("/api/v1/bookings/" + bookingId + "/payment-orders/" + view.paymentId()))
                .cacheControl(CacheControl.noStore()).body(view);
        } catch (SandboxPaymentOrders.Rejected rejected) {
            throw problem(rejected);
        }
    }

    @GetMapping("/{paymentId}")
    ResponseEntity<SandboxPaymentOrders.View> read(Authentication principal, @PathVariable UUID bookingId,
                                                    @PathVariable UUID paymentId) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.read(UUID.fromString(principal.getName()), bookingId, paymentId));
        } catch (SandboxPaymentOrders.Rejected rejected) {
            throw problem(rejected);
        }
    }

    private static ApiProblemException problem(SandboxPaymentOrders.Rejected rejected) {
        return switch (rejected.failure()) {
            case INVALID_REQUEST -> new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "Supply a valid idempotency key.");
            case MISSING -> new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND",
                "The resource was not found.");
            case HOLD_NOT_PAYABLE -> new ApiProblemException(HttpStatus.CONFLICT, "HOLD_NOT_PAYABLE",
                "This booking hold cannot be used for payment.");
            case UNAVAILABLE -> new ApiProblemException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                "Order creation is temporarily unavailable.");
        };
    }
}
