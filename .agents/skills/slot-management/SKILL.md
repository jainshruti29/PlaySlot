---
name: slot-management
description: "Implement PlaySlot slot generation, availability and maintenance blocks."
---

# Slot Management

## Workflow

Use physical court identity and half-open intervals. Convert venue-local hours to UTC and handle ambiguous or nonexistent local times deliberately. Apply maintenance and walk-in changes through the same inventory rules.

## Deliver and verify

Deliver generation or availability behavior verified for interval edges, regeneration and conflicting reservations.
