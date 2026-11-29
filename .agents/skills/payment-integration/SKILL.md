---
name: payment-integration
description: "Integrate Razorpay orders, payment verification and webhook processing."
---

# Payment Integration

## Workflow

Tie provider orders to booking ID, currency and paise amount. Verify webhook signatures on the raw request body, deduplicate events and reconcile authoritative provider state. Cover delayed, duplicated and out-of-order events without issuing duplicate side effects.

## Deliver and verify

Deliver provider adapter and sandbox or fixture evidence for success, mismatch and retry paths.
