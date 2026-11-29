---
name: cancellation-refund
description: "Implement PlaySlot cancellation and refund workflows."
---

# Cancellation Refund

## Workflow

Evaluate the booking's applicable policy using venue-local context and persist the policy outcome. Separate inventory release from provider refund execution. Use durable refund identity and reconcile pending, failed and repeated updates.

## Deliver and verify

Deliver lifecycle changes with tests for policy boundaries, repeated cancellation and refund failures.
