package com.playslot.notification.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import com.playslot.notification.application.port.out.NotificationChannel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "playslot.notification.sms.enabled", havingValue = "true")
class HttpSmsNotificationChannel implements NotificationChannel {
    private final HttpClient client;
    private final URI gateway;
    private final String token;
    private final ObjectMapper json;

    @Autowired
    HttpSmsNotificationChannel(@Value("${playslot.notification.sms.url}") String url,
                               @Value("${playslot.notification.sms.token}") String token, ObjectMapper json) {
        this(url, token, json, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build());
    }

    HttpSmsNotificationChannel(String url, String token, ObjectMapper json, HttpClient client) {
        try {
            gateway = URI.create(url);
        } catch (IllegalArgumentException invalidUrl) {
            throw new IllegalArgumentException("Configure a valid SMS gateway HTTPS URL");
        }
        if (!"https".equalsIgnoreCase(gateway.getScheme()) || gateway.getHost() == null
                || gateway.getUserInfo() != null || gateway.getFragment() != null || token.isBlank()) {
            throw new IllegalArgumentException("Configure an SMS gateway HTTPS URL and bearer token");
        }
        this.token = token;
        this.json = json;
        this.client = client;
    }

    @Override
    public Channel channel() {
        return Channel.SMS;
    }

    @Override
    public void send(Message message) {
        if (!message.destination().matches("\\+[1-9][0-9]{7,14}")) {
            throw new IllegalArgumentException("Invalid SMS destination");
        }
        try {
            var request = HttpRequest.newBuilder(gateway).timeout(Duration.ofSeconds(8))
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", message.deliveryId().toString())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                    Map.of("to", message.destination(), "body", message.body()))))
                .build();
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) throw new Unavailable();
        } catch (IOException failure) {
            throw new Unavailable();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Unavailable();
        }
    }
}
