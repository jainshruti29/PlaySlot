# ADR 0003 — Payment reconciliation and transactional outbox

**Status** Accepted baseline

**Date** 2026-11-30

## Context

Razorpay transactions occur independently of PostgreSQL commits. Callbacks and outbound calls can fail, repeat, or arrive after a hold expires. Notifications and settlement need to reflect durable business outcomes.

## Options considered

- Verify provider outcomes server-side and persist business changes with transactional outbox work.
- Send provider calls and notifications synchronously during the booking transaction.
- Introduce a broker for delivery with an explicit mechanism for coordinating database commits.

## Decision

Use server-side signature and provider outcome verification. Persist provider identities and retry-safe operation identities. Write corresponding outbox work in the same transaction as its owning state change. Execute provider calls outside the inventory transaction. Process work with retry-safe handlers and separate refund state. Route successful payments for expired holds to reconciliation without transferring a replacement claim.

## Consequences

Users can see intermediate payment and refund states. Delivery can repeat, so consumers deduplicate with durable identities. If a provider times out after accepting an outbound operation, reconcile by provider reference or a supported idempotency mechanism before retrying an ambiguous financial operation. Monitor outbox age, repeated failures, and unresolved reconciliation cases.

## Implementation in PS-085

The modular monolith publishes to a durable PostgreSQL feed. Database triggers
enqueue transactionally with booking and payment state changes. The publisher
commits the feed entry and acknowledgement together, using the event UUID
for deduplication. The refund consumer reads published refund requests and
retains its existing consumer receipts. [Payment operations](../lld/payment.md)

## Verification

Exercise duplicate and out-of-order callbacks, forged signatures, amount and currency mismatch, expiry races, timeout after provider acceptance, and a crash between external delivery and local acknowledgement. Verify that each financial operation converges and that multi-replica workers cannot apply the same state transition twice.
