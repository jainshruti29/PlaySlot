package com.playslot.payment.application.port.out;

public interface PaymentEventInbox {
    void record(WebhookDecoder.Receipt receipt);
}
