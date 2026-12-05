package com.playslot.booking.api;

import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.in.ReadBookings.Booking;
import com.playslot.booking.application.port.in.ReadBookings.Cursor;
import com.playslot.booking.application.port.in.ReadBookings.Page;
import com.playslot.shared.api.CursorPage;
import com.playslot.shared.api.CursorPageRequest;
import com.playslot.shared.api.CursorToken;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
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
        String token = CursorToken.encode(scope, cursor == null ? null
            : new CursorToken.Position(cursor.asOf(), cursor.createdAt(), cursor.bookingId()));
        return new CursorPage<>(page.items(), token, page.asOf());
    }

    private static Cursor decode(String token, String scope) {
        var position = CursorToken.decode(scope, token, "Supply a valid cursor for this booking list.");
        return position == null ? null : new Cursor(position.asOf(), position.createdAt(), position.id());
    }
}
