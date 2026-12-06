package com.playslot.notification.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.playslot.notification.application.port.out.NotificationChannel.Channel;

public interface CustomerNotificationWork {
    enum Template { REGISTRATION, BOOKING_CONFIRMATION, CANCELLATION, REFUND }
    enum Outcome { PENDING, SENT, FAILED, SKIPPED }

    record Delivery(UUID id, UUID lease, int attempts, Channel channel, Template template, String destination,
                    UUID bookingId, String venue, Instant startsAt, String timeZone, Long refundPaise,
                    String refundCurrency) {}

    List<Delivery> claimDue();

    void finish(Delivery delivery, Outcome outcome);
}
