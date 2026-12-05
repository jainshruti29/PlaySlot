package com.playslot.payment.infrastructure;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import com.playslot.payment.application.port.out.RefundProvider;
import java.util.concurrent.atomic.AtomicReference;

import com.playslot.payment.application.port.out.OrderProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import com.playslot.payment.application.port.out.CaptureLookup;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RazorpayOrderProviderTest {
    @Test
    void classifiesTransportTimeoutWithoutInventingAnOrderCaptureOrRefund() throws Exception {
        var client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
            .thenThrow(new HttpTimeoutException("fixture timeout"));
        var provider = new RazorpayOrderProvider(client, URI.create("http://127.0.0.1/v1/orders"),
            JsonMapper.builder().build(), "rzp_test_fixture", "fixture-secret");

        assertThatThrownBy(() -> provider.create(UUID.randomUUID(), 1500, "INR"))
            .isInstanceOf(OrderProvider.Uncertain.class);
        assertThatThrownBy(() -> provider.fetchCapture("pay_timeout080", "order_timeout080"))
            .isInstanceOf(OrderProvider.Uncertain.class);
        assertThatThrownBy(() -> provider.submit("pay_timeout080", UUID.randomUUID(), 750, "INR"))
            .isInstanceOf(OrderProvider.Uncertain.class);
        assertThatThrownBy(() -> provider.fetchRefund("pay_timeout080", "rfnd_timeout080", 750, "INR"))
            .isInstanceOf(OrderProvider.Uncertain.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {75025, 75026})
    void sendsPaiseAndChecksProviderResponse(long returnedPaise) throws Exception {
        var json = JsonMapper.builder().build();
        var operation = UUID.randomUUID();
        var body = new AtomicReference<String>();
        var method = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/orders", exchange -> {
            try (exchange) {
                method.set(exchange.getRequestMethod());
                body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] response = """
                    {"id":"order_fixture","currency":"INR","amount":%d,"receipt":"%s"}
                    """.formatted(returnedPaise, operation).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try (var client = HttpClient.newHttpClient()) {
            var adapter = new RazorpayOrderProvider(client,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/orders"),
                json, "rzp_test_fixture", "fixture-secret");
            if (returnedPaise == 75025) {
                assertThat(adapter.create(operation, 75025, "INR").id()).isEqualTo("order_fixture");
            } else {
                assertThatThrownBy(() -> adapter.create(operation, 75025, "INR"))
                    .isInstanceOf(OrderProvider.Uncertain.class);
            }
            assertThat(method.get()).isEqualTo("POST");
            var sent = json.readTree(body.get());
            assertThat(sent.path("amount").asLong()).isEqualTo(75025);
            assertThat(sent.path("currency").asText()).isEqualTo("INR");
            assertThat(sent.path("receipt").asText()).isEqualTo(operation.toString());
            assertThat(sent.path("partial_payment").asBoolean(true)).isFalse();
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"captured", "authorized"})
    void verifiesCaptureUsingProviderPaymentLookup(String status) throws Exception {
        var requestMethod = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/payments/pay_fixture", exchange -> {
            try (exchange) {
                requestMethod.set(exchange.getRequestMethod());
                byte[] payload = """
                    {"entity":"payment","id":"pay_fixture","order_id":"order_fixture","status":"%s",
                     "amount":75025,"amount_refunded":0,"currency":"INR"}
                    """.formatted(status).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        try (var client = HttpClient.newHttpClient()) {
            var adapter = new RazorpayOrderProvider(client,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/orders"),
                JsonMapper.builder().build(), "rzp_test_fixture", "fixture-secret");
            var found = adapter.fetchCapture("pay_fixture", "order_fixture");
            assertThat(adapter.fetchPayment("pay_fixture").state().name()).isEqualTo(status.toUpperCase(java.util.Locale.ROOT));
            if ("captured".equals(status)) {
                assertThat(found).contains(new CaptureLookup.Verified("pay_fixture", "order_fixture", 75025, "INR", 0));
            } else {
                assertThat(found).isEmpty();
            }
            assertThat(requestMethod.get()).isEqualTo("GET");
        } finally {
            server.stop(0);
        }
    }

    @org.junit.jupiter.api.Test
    void retriesRefundWithIdenticalRequestAndReadsProviderCompletion() throws Exception {
        var bodies = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var keys = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/payments/pay_fixture/", exchange -> {
            try (exchange) {
                boolean submit = "POST".equals(exchange.getRequestMethod());
                if (submit) {
                    keys.add(exchange.getRequestHeaders().getFirst("X-Refund-Idempotency"));
                    bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    if (calls.incrementAndGet() == 1) {
                        exchange.sendResponseHeaders(503, -1);
                        return;
                    }
                }
                byte[] response = """
                    {"id":"rfnd_fixture","payment_id":"pay_fixture","amount":750,"currency":"INR","status":"%s"}
                    """.formatted(submit ? "pending" : "processed").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try (var client = HttpClient.newHttpClient()) {
            var json = JsonMapper.builder().build();
            var operation = UUID.randomUUID();
            var adapter = new RazorpayOrderProvider(client,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/orders"),
                json, "rzp_test_fixture", "fixture-secret");
            assertThatThrownBy(() -> adapter.submit("pay_fixture", operation, 750, "INR"))
                .isInstanceOf(OrderProvider.Uncertain.class);
            assertThat(adapter.submit("pay_fixture", operation, 750, "INR").state())
                .isEqualTo(RefundProvider.State.SUBMITTED);
            assertThat(adapter.fetchRefund("pay_fixture", "rfnd_fixture", 750, "INR").state())
                .isEqualTo(RefundProvider.State.SUCCEEDED);
            assertThat(keys).containsExactly(operation.toString(), operation.toString());
            assertThat(bodies).hasSize(2);
            assertThat(bodies.getFirst()).isEqualTo(bodies.getLast());
            assertThat(json.readTree(bodies.getFirst()).path("amount").asLong()).isEqualTo(750);
        } finally {
            server.stop(0);
        }
    }
}
