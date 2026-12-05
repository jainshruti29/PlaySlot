package com.playslot.payment.application;

import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.FindActiveHold;
import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.payment.application.port.in.SandboxPaymentOrders;
import com.playslot.payment.application.port.out.OrderIntents;
import com.playslot.payment.application.port.out.OrderIntents.Intent;
import com.playslot.payment.application.port.out.OrderProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class CreateSandboxPaymentOrder implements SandboxPaymentOrders {
    private final FindActiveHold holds;
    private final ReadBookings bookings;
    private final OrderIntents intents;
    private final OrderProvider provider;

    CreateSandboxPaymentOrder(FindActiveHold holds, ReadBookings bookings, OrderIntents intents, OrderProvider provider) {
        this.holds = holds;
        this.bookings = bookings;
        this.intents = intents;
        this.provider = provider;
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    public View request(UUID actorId, UUID bookingId, String key) {
        if (key == null || key.isBlank() || !key.equals(key.strip()) || key.length() > 128 || key.indexOf(0) >= 0) {
            throw new Rejected(Failure.INVALID_REQUEST);
        }
        var hold = payable(actorId, bookingId);
        if (hold.totalPaise() < 100 || !"INR".equals(hold.currency())) {
            throw new Rejected(Failure.HOLD_NOT_PAYABLE);
        }

        var claim = intents.claim(bookingId, provider.publicKey(), hold.totalPaise(), hold.currency());
        var intent = claim.intent();
        if (claim.created()) {
            String externalId = null;
            try {
                var created = provider.create(intent.operationId(), intent.amountPaise(), intent.currency());
                if (created.amountPaise() == intent.amountPaise() && intent.currency().equals(created.currency())
                        && intent.operationId().toString().equals(created.receipt())) {
                    externalId = created.id();
                }
            } catch (OrderProvider.Uncertain ignored) {
                // Preserve the intent for reconciliation after an ambiguous provider response.
            }
            intents.finish(intent.id(), externalId);
            intent = intents.find(bookingId).orElseThrow();
        }
        return view(intent, isPayable(actorId, bookingId));
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    public View read(UUID actorId, UUID bookingId, UUID paymentId) {
        try {
            bookings.customerDetail(actorId, bookingId);
        } catch (ReadBookings.Missing missing) {
            throw new Rejected(Failure.MISSING);
        }
        var intent = intents.find(bookingId).filter(order -> order.id().equals(paymentId))
            .orElseThrow(() -> new Rejected(Failure.MISSING));
        return view(intent, isPayable(actorId, bookingId));
    }

    private FindActiveHold.ActiveHold payable(UUID actor, UUID booking) {
        try {
            return holds.find(actor, booking);
        } catch (FindActiveHold.Rejected rejected) {
            throw new Rejected(rejected.failure() == FindActiveHold.Failure.NOT_FOUND
                ? Failure.MISSING : Failure.HOLD_NOT_PAYABLE);
        }
    }

    private boolean isPayable(UUID actor, UUID booking) {
        try {
            payable(actor, booking);
            return true;
        } catch (Rejected rejected) {
            return false;
        }
    }

    private View view(Intent intent, boolean payable) {
        var checkout = payable && "ORDER_READY".equals(intent.status())
            ? new Checkout(intent.providerOrderId(), intent.publicKey()) : null;
        return new View(intent.id(), intent.bookingId(), intent.status(), intent.amountPaise(),
            intent.currency(), checkout, List.of());
    }
}
