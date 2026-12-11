# PS-096 — HTTP load baseline

## Reproduce

From `backend/`, use Java 21, Maven, a running Docker engine, and loopback ports.

```text
mvn -B -ntp -Pci-migrations "-Dit.test=PerformanceBaselineIT" "-Dplayslot.performance=true" clean verify
```

The [harness](../../../backend/src/test/java/com/playslot/PerformanceBaselineIT.java) starts Spring Boot on a random loopback port and provisions a disposable PostgreSQL 17/PostGIS container. Flyway migrates the database before the [fixture](../../../backend/src/test/resources/performance/fixture.sql) loads 3,000 venues, 9,021 courts, 108,252 indicative offers, and 972 hourly slots across two venues and three future dates. One fifth of the venues are drafts. The fixture uses one sport and geographically clustered venue locations. Booking requests use eight distinct signed customer sessions seeded for the benchmark.

Read cases warm the exact request six times, then use one or eight closed-loop clients. Availability uses a single date and one sport across 3 or 24 courts. The distinct-court quote and hold cases use eight courts with 11 slots each. The hot-slot case pre-creates quotes and submits eight attempts per slot over 12 rounds, waiting for each round before advancing. This separates hold contention from quote creation. The test checks one winner per round and no overlapping active claims.

The `PERF` output reports completed requests per second across the measured batch, client-side p50/p95/p99 in milliseconds, status counts, and sampled database lock waits and connection-pool waiters. A transport error or unexpected HTTP response counts as an error. Expected hot-slot conflicts count separately. `PERF-SQL` gives the top four statements by cumulative execution time for each workload. SQL time includes waits and can exceed wall-clock time when statements overlap. Pool and lock peaks are sampled, so they are lower bounds.

Redis caching, scheduled jobs, and external providers are outside this workload. The app, load generator, and database share one host. Compare results to the proposed p95 targets of 500 ms for search, 300 ms for availability, and 500 ms for hold creation using the documented fixture and concurrency. This workload supplies a local baseline. Staging targets require representative traffic, data, and deployment sizing.

## Measured baseline

Run on 2026-12-10 with Java 21, Windows x64 build 26200, eight logical processors visible to the host, and PostgreSQL 17/PostGIS under WSL2 Docker. The application used a 10-connection Hikari pool. Redis slot caching was disabled. All counts below exclude warm-up requests and hot-slot quote setup.

| Workload | Clients | Requests | Requests/s | p50 ms | p95 ms | p99 ms | Successes | Expected conflicts | Unexpected error rate |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Search, 5 km | 1 | 96 | 19.3 | 47.6 | 71.8 | 92.8 | 96 | 0 | 0% |
| Search, 5 km | 8 | 96 | 45.5 | 147.7 | 489.1 | 529.5 | 96 | 0 | 0% |
| Search, 50 km | 8 | 48 | 18.8 | 401.4 | 483.5 | 527.3 | 48 | 0 | 0% |
| Availability, 3 courts | 8 | 96 | 17.1 | 345.1 | 1,278.2 | 1,741.6 | 96 | 0 | 0% |
| Availability, 24 courts | 8 | 96 | 7.1 | 934.7 | 2,096.8 | 2,286.8 | 96 | 0 | 0% |
| Quote, distinct courts | 8 | 88 | 41.7 | 171.5 | 301.2 | 357.4 | 88 | 0 | 0% |
| Hold, distinct courts | 8 | 88 | 42.5 | 167.5 | 280.2 | 290.9 | 88 | 0 | 0% |
| Hold, hot slot | 8 | 96 | 25.8 | 205.1 | 318.6 | 394.1 | 12 | 84 | 0% |

The hot-slot case accepted one hold in each of 12 rounds, or 3.2 successful holds per second. The 84 expected `409 SLOT_UNAVAILABLE` responses account for 87.5% of its attempts. PostgreSQL recorded zero overlapping active claims across the run. Maven `verify` passed all 53 standard tests and the opt-in performance integration test.

## Bottlenecks

| Workload | Measured evidence | Follow-up |
| --- | --- | --- |
| Availability | Both cases exceeded the 300 ms proposed p95. Moving from 3 to 24 courts raised p95 from 1,278 to 2,097 ms. Each of the slot, court eligibility, and pricing reads rose from 288 to 2,304 calls across 96 requests. At 24 courts each of those statements averaged under 0.2 ms in PostgreSQL. The application reads these inputs court by court. The measurements implicate round-trip fan-out, with the remaining application, driver and serialization time still to be isolated. | Batch per-venue inventory, schedule and pricing reads. Compare statement counts, server profiles and response sizes before enabling or sizing a cache. |
| Search | The PostGIS statement averaged 35.48 ms at 5 km with one client, 114.36 ms with eight clients, and 406.73 ms at 50 km with eight clients. At eight clients widening the radius reduced throughput from 45.5 to 18.8 requests/s. Both p95 values were within 17 ms of the proposed 500 ms limit. | Profile the geography and indicative-price query at staging scale before raising the default load budget. Compare with the [larger SQL benchmark](search-performance.md). |
| Hot-slot hold | Lock sampling reached seven concurrent PostgreSQL lock waiters. The court inventory gate statement averaged 128.76 ms over 96 calls and dominated measured SQL time. Distinct-court holds had one sampled lock waiter at peak. | Preserve the court lock and database overlap invariant. Measure transaction time inside the lock before changing the write path. |

The sampler observed zero Hikari checkout waiters in every case. The 24-court response also contains eight times as many slots as the 3-court response, so query counts alone cannot quantify the contribution from response serialization. This run covers warmed, isolated workloads. Cold cache, mixed traffic, sustained load and staging capacity remain open.
