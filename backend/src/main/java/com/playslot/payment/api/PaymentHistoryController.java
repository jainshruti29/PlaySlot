package com.playslot.payment.api;

import java.util.UUID;

import com.playslot.payment.application.port.in.ReadPaymentHistory;
import com.playslot.payment.application.port.in.ReadPaymentHistory.Cursor;
import com.playslot.payment.application.port.in.ReadPaymentHistory.Entry;
import com.playslot.payment.application.port.in.ReadPaymentHistory.Receipt;
import com.playslot.shared.api.ApiProblemException;
import com.playslot.shared.api.CursorPage;
import com.playslot.shared.api.CursorPageRequest;
import com.playslot.shared.api.CursorToken;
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
class PaymentHistoryController {
    private final ReadPaymentHistory payments;

    PaymentHistoryController(ReadPaymentHistory payments) {
        this.payments = payments;
    }

    @GetMapping("/me/payments")
    ResponseEntity<CursorPage<Entry>> customerHistory(Authentication principal,
                                                       @Valid @ModelAttribute CursorPageRequest request) {
        UUID actor = UUID.fromString(principal.getName());
        String scope = "customer-payments:" + actor;
        return response(payments.forCustomer(actor, decode(scope, request.cursor()), request.limit()), scope);
    }

    @GetMapping("/admin/payments")
    ResponseEntity<CursorPage<Entry>> administratorHistory(Authentication principal,
                                                            @Valid @ModelAttribute CursorPageRequest request) {
        String scope = "admin-payments:" + principal.getName();
        return response(payments.forAdministrator(decode(scope, request.cursor()), request.limit()), scope);
    }

    @GetMapping("/bookings/{bookingId}/receipt")
    ResponseEntity<Receipt> receipt(Authentication principal, @PathVariable UUID bookingId) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(payments.customerReceipt(UUID.fromString(principal.getName()), bookingId));
        } catch (ReadPaymentHistory.MissingReceipt missing) {
            throw new ApiProblemException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The receipt was not found.");
        }
    }

    private static Cursor decode(String scope, String token) {
        var position = CursorToken.decode(scope, token, "Supply a valid cursor for this payment list.");
        return position == null ? null : new Cursor(position.asOf(), position.createdAt(), position.id());
    }

    private static ResponseEntity<CursorPage<Entry>> response(ReadPaymentHistory.Page page, String scope) {
        var cursor = page.nextCursor();
        var position = cursor == null ? null : new CursorToken.Position(cursor.asOf(), cursor.createdAt(), cursor.paymentId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new CursorPage<>(page.items(), CursorToken.encode(scope, position), page.asOf()));
    }
}
