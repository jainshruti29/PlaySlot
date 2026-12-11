# PS-097 — Booking resilience verification

Run from `backend/` with Java 21, Maven, a running Docker engine and loopback ports.

```text
mvn -B -ntp -Pci-migrations "-Dit.test=BookingResilienceIT,PaymentSchemaIT" "-Dplayslot.resilience=true" clean verify
```

The restart suite opens two independent Spring application contexts on ephemeral loopback ports. Both use the same disposable PostgreSQL data and test signing key. It pauses a disposable Redis container and stops and starts the PostgreSQL container. The payment and notification suite replaces external providers with controlled test doubles and uses PostgreSQL for committed state.

| Fault | Expected behavior and evidence |
| --- | --- |
| Redis outage | An already warmed Redis cache becomes unresponsive. Public availability falls back to PostgreSQL. Customers can reserve a free slot, and a second customer cannot hold that same slot. After Redis resumes, cache hits return and the held slot remains unavailable. |
| Payment timeout | A provider capture lookup failure leaves the booking in its authoritative state while verification is pending. Retry either drives confirmation from verified evidence or records a reconciliation finding when attempts are exhausted. A retryable refund submission reuses its stored provider operation identity. |
| Notification failure | A notification failure cannot roll back a committed booking. A concurrent worker respects the current lease. Backoff defers retries, retry exhaustion becomes observable, and a replacement worker can reclaim an expired lease without a stale acknowledgement overwriting the result. |
| PostgreSQL restart | A hold request while PostgreSQL is stopped returns a redacted `503 DEPENDENCY_UNAVAILABLE` during session verification. An open database transaction is rolled back. When PostgreSQL restarts, the application reconnects, the previously committed hold remains visible, and retrying the interrupted operation creates one hold for the second slot. |
| Application restart | A new application instance reads both persisted holds and authenticates the existing sessions. Replaying the second hold returns its original booking ID. An overlapping attempt returns a conflict. The database contains two active claims with zero overlap. |

The tests use a single host. They cover container restart and graceful application-context replacement. Host failure, multi-zone database failover, backup restore, and external provider outages in staging require separate evidence.

The first run on 2026-12-11 found that a database connection failure during bearer session verification surfaced as a misleading `403`. Session checks still fail closed, but a temporary database failure now returns a redacted `503 DEPENDENCY_UNAVAILABLE` without an authentication challenge. The restart test verifies the status and confirms that the failed request adds no active claim.

The final targeted Maven `clean verify` ran 53 standard tests and 34 integration tests with zero failures or skips. Flyway applied all 38 migrations to fresh fixtures. The restart scenario preserved two holds, replayed the original booking identifier and found zero overlapping active claims.
