---
name: booking-engine
description: "Implement or review PlaySlot booking lifecycle, slot holds and concurrent reservation writes."
---

# Booking Engine

## Workflow

Enforce overlap protection in PostgreSQL for each physical court across customer, walk-in and maintenance paths. Acquire multi-slot holds atomically in stable order and treat Redis as advisory. Make transitions and retries idempotent. Verify provider results server-side, keep provider calls outside database locks and reconcile late successes without reassigning an occupied court. Read [Booking rules](references/booking-rules.md) when changing booking or hold transitions.

## Deliver and verify

Deliver state transitions, transactional safeguards and tests for concurrent requests, expiry races, late payment, duplicate callbacks and partner conflicts.
