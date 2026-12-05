package com.playslot.payment.api;

import java.util.List;

import com.playslot.payment.application.port.in.PaymentReconciliationAlerts;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "playslot.payment.razorpay.enabled", havingValue = "true")
class PaymentReconciliationAlertsController {
    private final PaymentReconciliationAlerts alerts;

    PaymentReconciliationAlertsController(PaymentReconciliationAlerts alerts) {
        this.alerts = alerts;
    }

    @GetMapping("/api/v1/admin/payments/reconciliation/alerts")
    ResponseEntity<List<PaymentReconciliationAlerts.Alert>> open() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(alerts.openAlerts());
    }
}
