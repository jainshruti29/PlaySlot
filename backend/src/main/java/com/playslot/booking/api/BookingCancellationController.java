package com.playslot.booking.api;

import java.util.UUID;

import com.playslot.booking.application.port.in.CancelBooking;
import com.playslot.shared.api.ApiProblemException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BookingCancellationController {

    private final CancelBooking cancellations;

    BookingCancellationController(CancelBooking cancellations) {
        this.cancellations = cancellations;
    }

    @PostMapping("/api/v1/bookings/{bookingId}/cancellations")
    ResponseEntity<CancelBooking.Result> cancel(Authentication principal, @PathVariable UUID bookingId,
                                                @RequestHeader("Idempotency-Key") String key,
                                                @Valid @RequestBody CancellationInput input) {
        try {
            var result = cancellations.cancel(UUID.fromString(principal.getName()), bookingId, key, input.reasonCode());
            return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(result);
        } catch (CancelBooking.HoldExpired expired) {
            throw new ApiProblemException(HttpStatus.CONFLICT, "BOOKING_STATE_CONFLICT", "The booking hold expired.");
        } catch (CancelBooking.Rejected rejected) {
            throw switch (rejected.failure()) {
                case INVALID_REQUEST -> new ApiProblemException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "Supply a valid cancellation reason and idempotency key.");
                case MISSING -> new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND",
                    "The resource was not found.");
                case BOOKING_STATE_CONFLICT -> new ApiProblemException(HttpStatus.CONFLICT, "BOOKING_STATE_CONFLICT",
                    "The booking cannot transition to cancelled.");
                case CANCELLATION_NOT_ALLOWED -> new ApiProblemException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "CANCELLATION_NOT_ALLOWED", "The cancellation policy does not allow this request.");
                case IDEMPOTENCY_MISMATCH -> new ApiProblemException(HttpStatus.CONFLICT, "IDEMPOTENCY_MISMATCH",
                    "The idempotency key was used with a different cancellation reason.");
            };
        }
    }

    record CancellationInput(@NotNull CancelBooking.Reason reasonCode) {}
}
