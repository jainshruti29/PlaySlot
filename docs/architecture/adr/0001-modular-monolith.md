# ADR 0001 — Modular monolith first

**Status** Accepted baseline

**Date** 2026-11-30

## Context

PlaySlot must preserve the physical court inventory invariant while coordinating reservations, pricing, payments, and partner operations. Initial load, team boundaries, and independent deployment needs are unproven.

## Options considered

- Modular monolith with explicit domain ports and one deployable backend.
- Early independently deployed services with separate storage and remote contracts.
- One layered backend with shared persistence and few module boundaries.

## Decision

Use a Java 21 and Spring Boot modular monolith with hexagonal modules. Each module owns its business rules and data writes. Publish application ports for synchronous interactions and durable events for asynchronous reactions.

## Consequences

A single deployment and database reduce infrastructure, contract coordination, and incident response overhead. PostgreSQL can enforce inventory ownership and atomic holds within one transaction. Early microservices would add network failures, distributed workflow coordination, versioned service contracts, and independent on-call responsibilities before measured demand justifies them. The shared backend release and runtime are a common failure domain. Enforce ownership and dependency rules in code to keep extraction options open.

## Verification

Add module dependency checks once the Java project exists. Review boundaries when load tests or production telemetry expose a sustained scaling bottleneck that replica or database tuning cannot address, release cadence diverges materially, or a boundary requires demonstrably separate fault isolation and operational ownership. Before extraction prove the data contract, migration plan, failure behavior, and measurable benefit.
