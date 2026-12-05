package com.playslot.payment.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import com.playslot.payment.application.port.out.OrderProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
final class RazorpayOrderProvider implements OrderProvider {
    private static final URI ORDERS = URI.create("https://api.razorpay.com/v1/orders");
    private final HttpClient client;
    private final URI endpoint;
    private final ObjectMapper json;
    private final String keyId;
    private final String authorization;

    @org.springframework.beans.factory.annotation.Autowired
    RazorpayOrderProvider(ObjectMapper json,
                         @Value("${playslot.payment.razorpay.key-id}") String keyId,
                         @Value("${playslot.payment.razorpay.key-secret}") String secret) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build(), ORDERS, json, keyId, secret);
    }

    RazorpayOrderProvider(HttpClient client, URI endpoint, ObjectMapper json, String keyId, String secret) {
        if (!keyId.matches("rzp_test_[a-zA-Z0-9]+") || secret.isBlank()) {
            throw new IllegalArgumentException("Configure a Razorpay Test Mode key and secret");
        }
        this.client = client;
        this.endpoint = endpoint;
        this.json = json;
        this.keyId = keyId;
        this.authorization = "Basic " + Base64.getEncoder()
            .encodeToString((keyId + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String publicKey() {
        return keyId;
    }

    @Override
    public Created create(UUID operationId, long amountPaise, String currency) {
        String receipt = operationId.toString();
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(8))
            .header("Authorization", authorization).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                Map.of("amount", amountPaise, "currency", currency, "receipt", receipt, "partial_payment", false))))
            .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new Uncertain();
            }
            var result = json.readTree(response.body());
            String id = result.path("id").asText("");
            if (!id.matches("order_[a-zA-Z0-9]{1,154}") || !result.path("amount").isIntegralNumber()
                    || result.path("amount").asLong() != amountPaise
                    || !currency.equals(result.path("currency").asText())
                    || !receipt.equals(result.path("receipt").asText())) {
                throw new Uncertain();
            }
            return new Created(id, amountPaise, currency, receipt);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Uncertain();
        } catch (IOException | tools.jackson.core.JacksonException failure) {
            throw new Uncertain();
        }
    }
}
