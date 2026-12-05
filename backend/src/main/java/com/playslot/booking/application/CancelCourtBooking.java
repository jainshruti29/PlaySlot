package com.playslot.booking.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.CancelBooking;
import com.playslot.booking.application.port.in.CourtInventoryGates;
import com.playslot.booking.application.port.out.BookingReadStore;
import com.playslot.booking.application.port.out.CancellationStore;
import com.playslot.booking.application.port.out.CancellationStore.Target;
import com.playslot.booking.application.port.out.ReservationStore;
import com.playslot.venue.application.port.in.VenueBookingAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class CancelCourtBooking implements CancelBooking {

    private final CourtInventoryGates gates;
    private final ReservationStore inventory;
    private final CancellationStore store;
    private final BookingReadStore bookingReads;
    private final VenueBookingAccess venueAccess;
    private final int defaultCutoffHours;
    private final boolean defaultCustomerAllowed;

    CancelCourtBooking(CourtInventoryGates gates, ReservationStore inventory, CancellationStore store,
                       BookingReadStore bookingReads, VenueBookingAccess venueAccess,
                       @Value("${playslot.booking.cancellation.customer-cutoff-hours}") int defaultCutoffHours,
                       @Value("${playslot.booking.cancellation.customer-allowed}") boolean defaultCustomerAllowed) {
        if (defaultCutoffHours < 0 || defaultCutoffHours > 8760) {
            throw new IllegalArgumentException("Customer cancellation cutoff must be between 0 and 8760 hours");
        }
        this.gates = gates;
        this.inventory = inventory;
        this.store = store;
        this.bookingReads = bookingReads;
        this.venueAccess = venueAccess;
        this.defaultCutoffHours = defaultCutoffHours;
        this.defaultCustomerAllowed = defaultCustomerAllowed;
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PARTNER') && @resourceAccess.isSelf(authentication, #actorId)")
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = HoldExpired.class)
    public Result cancel(UUID actorId, UUID bookingId, String key, Reason reason) {
        if (bookingId == null || reason == null || key == null || key.isBlank() || !key.equals(key.strip())
                || key.length() > 128 || key.indexOf(0) >= 0) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }

        var target = target(bookingId);
        customerOrAuthorizedPartner(actorId, target, false);
        gates.lock(List.of(target.courtId()));
        target = target(bookingId);
        boolean customer = customerOrAuthorizedPartner(actorId, target, true);

        byte[] fingerprint = fingerprint(reason);
        var receipt = store.receipt(actorId, bookingId, key);
        if (receipt.isPresent()) {
            if (!MessageDigest.isEqual(fingerprint, receipt.get().fingerprint())) {
                throw new Rejected(Failure.IDEMPOTENCY_MISMATCH);
            }
            return receipt.get().result();
        }

        Instant now = inventory.databaseTime();
        boolean pending = "PENDING_PAYMENT".equals(target.status());
        if (pending && !now.isBefore(target.holdExpiresAt())) {
            if (!inventory.expireLockedHold(bookingId, now)) {
                throw new IllegalStateException("Expired booking hold could not be released");
            }
            throw new HoldExpired();
        }
        if (!pending && !"CONFIRMED".equals(target.status())) {
            throw new Rejected(Failure.BOOKING_STATE_CONFLICT);
        }

        Instant cutoff = null;
        if (customer && !pending) {
            int cutoffHours = target.cutoffHours() == null ? defaultCutoffHours : target.cutoffHours();
            cutoff = target.startsAt().minus(cutoffHours, ChronoUnit.HOURS);
            boolean allowed = target.customerAllowed() == null ? defaultCustomerAllowed : target.customerAllowed();
            if (!"CUSTOMER".equals(target.channel()) || !allowed || now.isAfter(cutoff)) {
                throw new Rejected(Failure.CANCELLATION_NOT_ALLOWED);
            }
        }
        if (!now.isBefore(target.startsAt()) || (pending && !customer)) {
            throw new Rejected(Failure.CANCELLATION_NOT_ALLOWED);
        }

        boolean refundRequired = !pending && "CUSTOMER".equals(target.channel())
            && (!customer || target.refundBasisPoints() > 0);
        store.cancel(target, actorId, customer, reason, now, cutoff, refundRequired);
        var updated = bookingReads.venueDetail(target.venueId(), bookingId).orElseThrow();
        var result = new Result(updated, refundRequired);
        store.saveReceipt(actorId, bookingId, key, fingerprint, result);
        return result;
    }

    private Target target(UUID bookingId) {
        return store.find(bookingId).orElseThrow(() -> new Rejected(Failure.MISSING));
    }

    private boolean customerOrAuthorizedPartner(UUID actorId, Target target, boolean lockMembership) {
        var authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities();
        if (actorId.equals(target.customerId()) && authorities.stream().anyMatch(a -> "ROLE_CUSTOMER".equals(a.getAuthority()))) {
            return true;
        }
        if (authorities.stream().anyMatch(a -> "ROLE_PARTNER".equals(a.getAuthority()))
                && venueAccess.canCancelReservations(actorId, target.venueId(), lockMembership)) {
            return false;
        }
        throw new Rejected(Failure.MISSING);
    }

    private static byte[] fingerprint(Reason reason) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(reason.name().getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JDK SHA-256 support is required", error);
        }
    }
}
