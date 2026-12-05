package com.playslot.payment.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.out.CaptureLookup.Verified;

public interface CaptureWork {
    record Event(UUID account, String id, String orderRef, String paymentRef, int retries) {}
    record Order(UUID id, UUID bookingId, long amountPaise, String currency) {}

    List<Event> due(String merchantReference, int limit);
    Optional<Order> order(Event event, String orderRef);
    boolean lock(Event event);
    Optional<UUID> saveCapture(Event event, Order order, Verified capture);
    void updateOrder(Order order);
    void review(Event event, UUID attemptId, String reason);
    void finish(Event event, String failure);
    void retry(Event event);
}
