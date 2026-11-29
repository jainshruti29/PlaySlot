---
name: event-driven-architecture
description: "Design PlaySlot domain events and transactional outbox processing."
---

# Event Driven Architecture

## Workflow

Persist outbox events with the business update. Define event identity, ordering scope and retry behavior. Make consumers idempotent and recover from a crash after external delivery but before acknowledgement.

## Deliver and verify

Deliver event contracts and processing behavior verified with retries and duplicates.
