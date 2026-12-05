package com.playslot.payment.application;

import com.playslot.payment.application.port.in.ReceivePaymentWebhook;
import com.playslot.payment.application.port.out.PaymentEventInbox;
import com.playslot.payment.application.port.out.WebhookDecoder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

@Service
@ConditionalOnProperty(name = "playslot.payment.razorpay.webhook.enabled", havingValue = "true")
class IngestPaymentWebhook implements ReceivePaymentWebhook {

    private final WebhookDecoder decoder;
    private final PaymentEventInbox inbox;

    IngestPaymentWebhook(WebhookDecoder decoder, PaymentEventInbox inbox) {
        this.decoder = decoder;
        this.inbox = inbox;
    }

    @Override
    public void receive(String eventId, String signature, byte[] body) {
        var receipt = decoder.verify(eventId, signature, body);
        try {
            inbox.record(receipt);
        } catch (DataAccessException | TransactionException failed) {
            throw new Rejected(Failure.UNAVAILABLE);
        }
    }
}
