# ADR 0005 — Fixed-duration slot grid

**Status** Proposed
**Date** 2026-12-03

## Context

Customers, venue operators, and maintenance share a physical court. The MVP needs inventory that is easy to browse and quote and can represent venue-local opening hours, calendar changes and multi-sport courts.

## Options considered

- Use one configurable fixed-duration grid per physical court, with future local-date changes.
- Let each sport define its own slot boundaries.
- Let users propose arbitrary start times and durations within operating hours.

## Decision

Use one court-level grid anchored at the start of each venue-local day, with fixed elapsed minutes per cell and UTC identity. Start with 15, 30 and 60 minute options, defaulting to 60 minutes pending approval. Allow consecutive eligible cells in one claim. Keep the independent PostgreSQL interval invariant in [ADR 0002](0002-postgresql-court-inventory.md).

## Consequences

Partners can change duration on a future local date. A grid cell must fit entirely inside effective opening hours. Repeated local clock labels remain distinct UTC cells and include their offsets in presentation. Arbitrary customer starts and per-sport grids are outside the MVP. Historical slot and quote identities survive regeneration.

## Verification

Review the [slot inventory LLD](../lld/slot-inventory.md) for daylight-saving transitions, effective-date edits, concurrent hold and maintenance contention, and partial-hour boundaries before accepting the decision.
