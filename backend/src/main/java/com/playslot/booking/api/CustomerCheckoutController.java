package com.playslot.booking.api;

import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.CustomerCheckout;
import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.in.ReserveSlots;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class CustomerCheckoutController {

    private final CustomerCheckout checkout;

    CustomerCheckoutController(CustomerCheckout checkout) {
        this.checkout = checkout;
    }

    @PostMapping("/booking-quotes")
    ResponseEntity<CustomerCheckout.Quote> quote(Authentication principal, @RequestHeader("Idempotency-Key") String key,
                                                @Valid @RequestBody QuoteInput input) {
        try {
            return created(checkout.quote(actor(principal), key,
                new CustomerCheckout.Selection(input.courtId(), input.sportId(), input.slotIds())));
        } catch (ReserveSlots.Rejected error) {
            throw problem(error.failure());
        }
    }

    @PostMapping("/bookings")
    ResponseEntity<ReadBookings.Booking> reserve(Authentication principal, @RequestHeader("Idempotency-Key") String key,
                                                 @Valid @RequestBody HoldInput input) {
        try {
            return created(checkout.reserve(actor(principal), key, input.quoteId()));
        } catch (ReserveSlots.Rejected error) {
            throw problem(error.failure());
        }
    }

    private static UUID actor(Authentication principal) {
        return UUID.fromString(principal.getName());
    }

    private static <T> ResponseEntity<T> created(T body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(body);
    }

    private static ApiProblemException problem(ReserveSlots.Failure failure) {
        return switch (failure) {
            case INVALID_REQUEST -> new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "Supply a valid idempotency key and consecutive sessions on one court.");
            case SLOT_UNAVAILABLE -> new ApiProblemException(HttpStatus.CONFLICT, "SLOT_UNAVAILABLE",
                "One or more sessions are no longer available.");
            case QUOTE_EXPIRED -> new ApiProblemException(HttpStatus.CONFLICT, "QUOTE_EXPIRED", "The price quote expired.");
            case QUOTE_USED -> new ApiProblemException(HttpStatus.CONFLICT, "QUOTE_ALREADY_USED", "The quote was already used.");
            case IDEMPOTENCY_MISMATCH -> new ApiProblemException(HttpStatus.CONFLICT, "IDEMPOTENCY_MISMATCH",
                "The idempotency key was used with a different request.");
        };
    }

    record QuoteInput(@NotNull UUID courtId, @NotNull UUID sportId, @NotNull @Size(min = 1, max = 48) List<@NotNull UUID> slotIds) {}

    record HoldInput(@NotNull UUID quoteId) {}
}
