# ADR 0002 — PostgreSQL court inventory

**Status** Accepted baseline

**Date** 2026-11-30

## Context

Customers, partners, and maintenance can claim the same physical court, including courts shared by multiple sports. Search and availability reads may be stale.

## Options considered

- PostgreSQL enforces court interval overlap, with Redis used for advisory reads.
- A Redis lock or application check guards writes across all callers.
- Database uniqueness guards fixed slot identifiers, requiring every channel to share a canonical fixed grid.

## Decision

Booking owns persisted active claims and shares its write path with walk-ins and maintenance. Enforce non-overlap per physical court in PostgreSQL, use half-open intervals, and create or release multi-slot claims atomically. A partial GiST exclusion constraint over court and UTC timestamp range is the proposed implementation. Validate extension availability, index behavior, and expiration transitions before selecting the final schema. Treat Redis as disposable. Use a configurable hold duration. Five minutes remains a proposed product default.

## Consequences

Lagging cache entries can show a slot that the hold transaction later rejects. Expiry and confirmation must serialize on persisted state. The database enforcement must account for expired holds even if cleanup work runs late. The implementation can retire an expired claim transactionally before a new write or keep it blocking until a defined cleanup deadline. Publish user-visible behavior and monitor the chosen approach.

## Verification

Test concurrent overlapping and adjacent intervals, conflicting claim types and sports, multi-slot rollback, expired claims, confirmation versus expiry, and court retirement. Measure hot-court contention and verify rejection semantics and recovery after a process restart.
