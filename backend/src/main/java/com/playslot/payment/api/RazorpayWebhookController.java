package com.playslot.payment.api;

import java.io.IOException;
import jakarta.servlet.http.HttpServletRequest;

import com.playslot.payment.application.port.in.ReceivePaymentWebhook;
import com.playslot.shared.api.ApiProblemException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "playslot.payment.razorpay.webhook.enabled", havingValue = "true")
class RazorpayWebhookController {

    private static final int MAX_BODY_BYTES = 256 * 1024;
    private final ReceivePaymentWebhook webhook;

    RazorpayWebhookController(ReceivePaymentWebhook webhook) {
        this.webhook = webhook;
    }

    @PostMapping(path = "/api/v1/webhooks/razorpay", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> receive(HttpServletRequest request) {
        try {
            String signature = singleHeader(request, "X-Razorpay-Signature");
            if (signature == null) {
                throw new ReceivePaymentWebhook.Rejected(ReceivePaymentWebhook.Failure.INVALID_SIGNATURE);
            }
            if (request.getContentLengthLong() > MAX_BODY_BYTES) {
                throw invalidPayload();
            }
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length == 0 || body.length > MAX_BODY_BYTES) {
                throw invalidPayload();
            }
            webhook.receive(singleHeader(request, "X-Razorpay-Event-Id"), signature, body);
            return ResponseEntity.noContent().build();
        } catch (IOException invalid) {
            throw invalidPayload();
        } catch (ReceivePaymentWebhook.Rejected rejected) {
            throw switch (rejected.failure()) {
                case INVALID_SIGNATURE -> new ApiProblemException(HttpStatus.UNAUTHORIZED,
                    "INVALID_WEBHOOK_SIGNATURE", "Webhook authentication failed.");
                case INVALID_PAYLOAD -> invalidPayload();
                case UNAVAILABLE -> new ApiProblemException(HttpStatus.SERVICE_UNAVAILABLE,
                    "DEPENDENCY_UNAVAILABLE", "Webhook receipt storage is temporarily unavailable.");
            };
        }
    }

    private static String singleHeader(HttpServletRequest request, String name) {
        var values = request.getHeaders(name);
        if (!values.hasMoreElements()) return null;
        String value = values.nextElement();
        return values.hasMoreElements() ? null : value;
    }

    private static ApiProblemException invalidPayload() {
        return new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
            "The webhook payload is invalid.");
    }
}
