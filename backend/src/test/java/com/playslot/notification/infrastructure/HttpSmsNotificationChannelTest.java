package com.playslot.notification.infrastructure;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.UUID;

import com.playslot.notification.application.port.out.NotificationChannel.Message;
import com.playslot.notification.application.port.out.NotificationChannel.Unavailable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HttpSmsNotificationChannelTest {
    @Test
    void sendsGatewayRequestWithDeliveryIdentityAndMapsTimeout() throws Exception {
        var client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<Void>>any()))
            .thenThrow(new HttpTimeoutException("fixture"));
        var gateway = new HttpSmsNotificationChannel("https://sms.example.test/messages", "fixture-token",
            JsonMapper.builder().build(), client);
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> gateway.send(new Message(id, "+12025550117", "Fixture", "Booked")))
            .isInstanceOf(Unavailable.class);
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(request.capture(), any());
        assertThat(request.getValue().uri().getHost()).isEqualTo("sms.example.test");
        assertThat(request.getValue().method()).isEqualTo("POST");
        assertThat(request.getValue().headers().firstValue("Idempotency-Key")).contains(id.toString());
        assertThat(request.getValue().headers().firstValue("Authorization")).contains("Bearer fixture-token");
    }

    @Test
    void rejectsAnUnencryptedGatewayBeforeSending() {
        assertThatThrownBy(() -> new HttpSmsNotificationChannel("http://sms.example.test/messages", "fixture-token",
            JsonMapper.builder().build(), mock(HttpClient.class))).isInstanceOf(IllegalArgumentException.class);
    }
}
