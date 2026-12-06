package com.playslot.notification.application;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.playslot.notification.application.port.out.CustomerNotificationWork.Delivery;
import com.playslot.notification.application.port.out.CustomerNotificationWork.Template;
import com.playslot.notification.application.port.out.NotificationChannel.Message;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class NotificationTemplates {
    private static final Pattern VARIABLE = Pattern.compile("\\{([a-zA-Z][a-zA-Z0-9]*)}");
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("d MMM uuuu HH:mm z", Locale.ENGLISH);
    private static final Set<String> BOOKING_FIELDS = Set.of("bookingId", "venue", "startsAt");
    private final Map<Template, Copy> templates = new EnumMap<>(Template.class);

    NotificationTemplates(Environment environment) {
        add(environment, Template.REGISTRATION, "registration", Set.of(), "Welcome to PlaySlot",
            "Your PlaySlot account is ready. Sign in to find and book a sports venue.");
        add(environment, Template.BOOKING_CONFIRMATION, "booking-confirmation", BOOKING_FIELDS,
            "Your PlaySlot booking is confirmed",
            "Your booking {bookingId} at {venue} is confirmed. The session starts at {startsAt}.");
        add(environment, Template.CANCELLATION, "cancellation", BOOKING_FIELDS, "Your PlaySlot booking was cancelled",
            "Booking {bookingId} at {venue}, scheduled for {startsAt}, was cancelled.");
        add(environment, Template.REFUND, "refund", Set.of("bookingId", "venue", "startsAt", "amount"),
            "Your PlaySlot refund was processed",
            "A refund of {amount} was processed for booking {bookingId} at {venue}.");
    }

    Message render(Delivery delivery) {
        var fields = switch (delivery.template()) {
            case REGISTRATION -> Map.<String, String>of();
            case BOOKING_CONFIRMATION, CANCELLATION -> Map.of("bookingId", delivery.bookingId().toString(),
                "venue", delivery.venue(), "startsAt", sessionTime(delivery));
            case REFUND -> Map.of("bookingId", delivery.bookingId().toString(), "venue", delivery.venue(),
                "startsAt", sessionTime(delivery), "amount", delivery.refundCurrency() + " " +
                    BigDecimal.valueOf(delivery.refundPaise(), 2).toPlainString());
        };
        var copy = templates.get(delivery.template());
        String subject = substitute(copy.subject(), fields);
        if (subject.contains("\r") || subject.contains("\n")) throw new IllegalArgumentException("Unsafe subject");
        return new Message(delivery.id(), delivery.destination(), subject, substitute(copy.body(), fields));
    }

    private static String sessionTime(Delivery delivery) {
        return LOCAL_TIME.withZone(ZoneId.of(delivery.timeZone())).format(delivery.startsAt());
    }

    private void add(Environment environment, Template template, String key, Set<String> fields,
                     String defaultSubject, String defaultBody) {
        String prefix = "playslot.notification.templates." + key + ".";
        String subject = environment.getProperty(prefix + "subject", defaultSubject);
        String body = environment.getProperty(prefix + "body", defaultBody);
        if (subject.isBlank() || subject.contains("\r") || subject.contains("\n") || body.isBlank()
                || hasUnknownVariable(subject, fields) || hasUnknownVariable(body, fields)) {
            throw new IllegalArgumentException("Invalid notification template configuration: " + key);
        }
        templates.put(template, new Copy(subject, body));
    }

    private static boolean hasUnknownVariable(String value, Set<String> fields) {
        return VARIABLE.matcher(value).results().anyMatch(match -> !fields.contains(match.group(1)));
    }

    private static String substitute(String value, Map<String, String> fields) {
        return VARIABLE.matcher(value).replaceAll(match -> Matcher.quoteReplacement(fields.get(match.group(1))));
    }

    private record Copy(String subject, String body) {}
}
