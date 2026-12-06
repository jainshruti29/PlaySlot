package com.playslot.notification.application.port.out;

import java.util.UUID;

public interface NotificationChannel {
    enum Channel { EMAIL, SMS }

    record Message(UUID deliveryId, String destination, String subject, String body) {}

    Channel channel();

    void send(Message message);

    final class Unavailable extends RuntimeException {
        public Unavailable() {
            super("Notification provider could not acknowledge delivery");
        }
    }
}
