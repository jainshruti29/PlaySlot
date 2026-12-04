package com.playslot.booking.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.in.ReadBookings.Booking;
import com.playslot.booking.application.port.in.ReadBookings.Cursor;
import com.playslot.booking.application.port.in.ReadBookings.Page;
import com.playslot.shared.api.ApiProblemException;
import com.playslot.shared.api.CursorPage;
import com.playslot.shared.api.CursorPageRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class BookingHistoryController {

    private static final Instant EARLIEST_CURSOR = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST_CURSOR = Instant.parse("9999-12-31T23:59:59.999999Z");
    private final ReadBookings bookings;

    BookingHistoryController(ReadBookings bookings) {
        this.bookings = bookings;
    }

    @GetMapping("/bookings")
    ResponseEntity<CursorPage<Booking>> customerHistory(Authentication principal,
                                                      @Valid @ModelAttribute CursorPageRequest input) {
        UUID actor = actor(principal);
        String scope = "customer:" + actor;
        return privateResponse(response(bookings.customerHistory(actor, decode(input.cursor(), scope), input.limit()), scope));
    }

    @GetMapping("/bookings/{bookingId}")
    ResponseEntity<Booking> customerDetail(Authentication principal, @PathVariable UUID bookingId) {
        return privateResponse(bookings.customerDetail(actor(principal), bookingId));
    }

    @GetMapping("/partner/venues/{venueId}/reservations")
    ResponseEntity<CursorPage<Booking>> venueHistory(Authentication principal, @PathVariable UUID venueId,
                                                     @Valid @ModelAttribute CursorPageRequest input) {
        UUID actor = actor(principal);
        String scope = "venue:" + venueId + ":" + actor;
        return privateResponse(response(bookings.venueHistory(actor, venueId, decode(input.cursor(), scope), input.limit()), scope));
    }

    @GetMapping("/partner/venues/{venueId}/reservations/{bookingId}")
    ResponseEntity<Booking> venueDetail(Authentication principal, @PathVariable UUID venueId,
                                        @PathVariable UUID bookingId) {
        return privateResponse(bookings.venueDetail(actor(principal), venueId, bookingId));
    }

    private static UUID actor(Authentication principal) {
        return UUID.fromString(principal.getName());
    }

    private static <T> ResponseEntity<T> privateResponse(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static CursorPage<Booking> response(Page page, String scope) {
        var cursor = page.nextCursor();
        String token = cursor == null ? null : Base64.getUrlEncoder().withoutPadding().encodeToString(
            (scope + "|" + cursor.asOf() + "|" + cursor.createdAt() + "|" + cursor.bookingId())
                .getBytes(StandardCharsets.US_ASCII));
        return new CursorPage<>(page.items(), token, page.asOf());
    }

    private static Cursor decode(String token, String scope) {
        if (token == null) {
            return null;
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.US_ASCII).split("\\|", -1);
            if (parts.length != 4 || !scope.equals(parts[0])) {
                throw new IllegalArgumentException();
            }
            Instant asOf = Instant.parse(parts[1]);
            Instant createdAt = Instant.parse(parts[2]);
            if (asOf.isAfter(LATEST_CURSOR) || createdAt.isBefore(EARLIEST_CURSOR) || createdAt.isAfter(asOf)) {
                throw new IllegalArgumentException();
            }
            return new Cursor(asOf, createdAt, UUID.fromString(parts[3]));
        } catch (IllegalArgumentException | DateTimeParseException error) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Supply a valid cursor for this booking list.");
        }
    }
}
