package com.playslot.payment.application.port.in;

import java.time.Instant;
import java.util.List;

public interface PaymentReconciliationAlerts {
    record Alert(String subject, String finding, long count, Instant oldestOpenedAt) {}

    List<Alert> openAlerts();
}
