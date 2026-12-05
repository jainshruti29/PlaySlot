package com.playslot.payment.infrastructure;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.playslot.payment.application.port.out.OrderProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RazorpayOrderProviderTest {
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
}
