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
import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.out.CaptureLookup;
import com.playslot.payment.application.port.out.OrderProvider;
import com.playslot.payment.application.port.out.RefundProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
final class RazorpayOrderProvider implements OrderProvider, CaptureLookup, RefundProvider {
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

    @Override
    public Optional<Verified> fetchCapture(String paymentId, String orderId) {
        if (paymentId != null) {
            if (!paymentId.matches("pay_[a-zA-Z0-9]{1,154}")) throw new Uncertain();
            var result = fetch("payments/" + paymentId);
            if (!paymentId.equals(result.path("id").asText())) throw new Uncertain();
            return capture(result);
        }
        if (orderId == null || !orderId.matches("order_[a-zA-Z0-9]{1,154}")) throw new Uncertain();
        var items = fetch("orders/" + orderId + "/payments").path("items");
        if (!items.isArray()) throw new Uncertain();
        Verified found = null;
        for (var payment : items) {
            var capture = capture(payment);
            if (capture.isPresent()) {
                if (found != null || !orderId.equals(capture.get().orderId())) throw new Uncertain();
                found = capture.get();
            }
        }
        return Optional.ofNullable(found);
    }

    private tools.jackson.databind.JsonNode fetch(String path) {
        var request = HttpRequest.newBuilder(endpoint.resolve(path)).timeout(Duration.ofSeconds(8))
            .header("Authorization", authorization).header("Accept", "application/json").GET().build();
        try {
            var result = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (result.statusCode() / 100 != 2) throw new Uncertain();
            return json.readTree(result.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Uncertain();
        } catch (IOException | tools.jackson.core.JacksonException invalid) {
            throw new Uncertain();
        }
    }

    private static Optional<Verified> capture(tools.jackson.databind.JsonNode node) {
        if (!"payment".equals(node.path("entity").asText())) throw new Uncertain();
        String status = node.path("status").asText();
        if (!"captured".equals(status) && !"refunded".equals(status)) return Optional.empty();
        String payment = node.path("id").asText("");
        String order = node.path("order_id").asText("");
        String currency = node.path("currency").asText("");
        long amount = node.path("amount").asLong(-1);
        long refunded = node.path("amount_refunded").asLong(-1);
        if (!payment.matches("pay_[a-zA-Z0-9]{1,154}") || !order.matches("order_[a-zA-Z0-9]{1,154}")
                || !currency.matches("[A-Z]{3}") || !node.path("amount").isIntegralNumber()
                || !node.path("amount_refunded").isIntegralNumber() || amount <= 0 || amount > 9007199254740991L
                || refunded < 0 || refunded > amount || ("refunded".equals(status) && refunded == 0)) {
            throw new Uncertain();
        }
        return Optional.of(new Verified(payment, order, amount, currency, refunded));
    }

    @Override
    public Result submit(String paymentId, UUID operationId, long amountPaise, String currency) {
        requirePaymentRef(paymentId);
        var request = HttpRequest.newBuilder(endpoint.resolve("payments/" + paymentId + "/refund"))
            .timeout(Duration.ofSeconds(8)).header("Authorization", authorization)
            .header("Content-Type", "application/json").header("X-Refund-Idempotency", operationId.toString())
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                new RefundRequest(amountPaise, "normal", operationId.toString())))).build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) throw new Uncertain();
            return refund(json.readTree(response.body()), paymentId, null, amountPaise, currency);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Uncertain();
        } catch (IOException | tools.jackson.core.JacksonException invalid) {
            throw new Uncertain();
        }
    }

    @Override
    public Result fetchRefund(String paymentId, String refundId, long amountPaise, String currency) {
        requirePaymentRef(paymentId);
        if (!refundId.matches("rfnd_[a-zA-Z0-9]{1,154}")) throw new Uncertain();
        return refund(fetch("payments/" + paymentId + "/refunds/" + refundId),
            paymentId, refundId, amountPaise, currency);
    }

    private static void requirePaymentRef(String paymentId) {
        if (!paymentId.matches("pay_[a-zA-Z0-9]{1,154}")) throw new Uncertain();
    }

    private record RefundRequest(long amount, String speed, String receipt) {}

    private static Result refund(tools.jackson.databind.JsonNode node, String paymentId, String expectedId,
                                 long amount, String currency) {
        var id = node.path("id").asText("");
        var responseCurrency = node.path("currency").asText("");
        if (!id.matches("rfnd_[a-zA-Z0-9]{1,154}") || (expectedId != null && !id.equals(expectedId))
                || !paymentId.equals(node.path("payment_id").asText())
                || !node.path("amount").isIntegralNumber() || node.path("amount").asLong() != amount
                || (!responseCurrency.isEmpty() && !currency.equals(responseCurrency))) throw new Uncertain();
        return new Result(id, switch (node.path("status").asText()) {
            case "pending" -> State.SUBMITTED;
            case "processed" -> State.SUCCEEDED;
            case "failed" -> State.FAILED;
            default -> throw new Uncertain();
        });
    }
}
