---
name: flyway-migration
description: "Create and verify PlaySlot database migrations."
---

# Flyway Migration

## Workflow

Keep applied migrations immutable. Sequence schema and application changes for compatible rollout, including existing records and backfills. Assess lock duration and recovery before adding constraints.

## Deliver and verify

Deliver versioned migration files verified from an empty schema and the affected previous schema where feasible.
