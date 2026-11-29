---
name: notification-engine
description: "Implement PlaySlot booking messages and reminders."
---

# Notification Engine

## Workflow

Trigger delivery from committed business events. Deduplicate by business event, recipient and channel. Schedule reminders from venue-local session time and suppress obsolete messages after cancellation.

## Deliver and verify

Deliver templates and delivery behavior verified for retries, cancellation and time conversion.
