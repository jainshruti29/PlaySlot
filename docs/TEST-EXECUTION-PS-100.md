# PS-100 regression and defect closure

The regression started at `b0b9107`. The release decision follows the critical requirements and high-priority dispositions in the [master test plan](MASTER-TEST-PLAN.md).

## Commands and evidence

| Check | Command | Observed result |
| --- | --- | --- |
| Frontend lint and formatting | `node node_modules/eslint/bin/eslint.js . --max-warnings 0` and `node node_modules/prettier/bin/prettier.cjs --check .` | Passed |
| Frontend tests | `node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=30000` | 40 passed across 10 files |
| Frontend types and build | `node node_modules/typescript/bin/tsc --noEmit` and `node node_modules/vite/bin/vite.js build` | Passed. Vite warned about the 585 kB main chunk before compression. |
| Frontend install and advisory audit | `npm ci --no-audit --no-fund` and `npm audit --json` with npm 11.6.2 | Clean install passed in an isolated directory. The registry audit reported zero known vulnerabilities. |
| Dependency inventories | `mvn -B -ntp -DincludeTestScope=true -DoutputFormat=json org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeBom` and CI-pinned OSV Scanner 2.7.1 `scan source --lockfile=/inputs/bom.json --lockfile=/inputs/package-lock.json` | No issues found in 210 Maven components and 329 npm packages. |
| Backend baseline | `mvn -o -B -ntp -Pci-migrations -Dplayslot.e2e=true -Dplayslot.resilience=true -Dplayslot.performance=true clean verify` | 53 Surefire tests and 5 booking concurrency tests passed. The resilience fixture timed out connecting to PostgreSQL before its assertions ran. |
| Backend with auth fix | Same Maven command using an isolated local Maven cache | 53 Surefire tests passed. Failsafe ran 127 tests, with 123 passes, 3 failures and 1 error. The new authentication budget scenario passed, as did all 5 concurrency tests, the resilience scenario, and all 33 payment and operations tests. |
| Focused backend rerun | Same profile with `-Dit.test=CustomerJourneyIT,FlywayMigrationIT#limitsPasswordEntryByNormalizedEmailAndResetsTheWindow+rejectsExpiredCodeAndCapsRequestsWithoutChangingPublicResponse+slotSchedulerCoordinatesIndependentConnectionsAndReleasesAfterFailure,PerformanceBaselineIT` and the browser and performance flags | 53 Surefire tests passed. Failsafe passed the authentication budget, scheduler and performance scenarios. The browser harness failed on timeouts. The recovery runner passed a Mailpit URL with a missing host. |
| Recovery confirmation | `mvn -o -B -ntp -Pci-migrations "-Dit.test=FlywayMigrationIT#rejectsExpiredCodeAndCapsRequestsWithoutChangingPublicResponse" -DskipTests=false verify` with a valid loopback Mailpit URL | Build succeeded. All 53 Surefire tests and the selected recovery integration test passed. |
| GitHub CI lookup | `gh run list --repo jainshruti29/PlaySlot --commit b0b9107 --workflow ci.yml --json databaseId,headSha,status,conclusion,url` | No matching workflow run returned. |

The Maven commands used cached dependencies, disposable services, and an absolute `playslot.openapi` path when running from a temporary backend snapshot. The earlier browser matrix is recorded separately. [PS-099 browser results](BROWSER-TESTING.md)

The first complete attempt measured local p95 latency of 876 ms for concurrent 5 km search, 813 ms for concurrent 50 km search, 393 ms for availability with 3 courts, and 4,120 ms with 24 courts. Quotes and holds on distinct courts measured 2,297 ms and 367 ms respectively. The test stopped during hot-slot quotes before it could measure hot-slot holds. These results exceed some proposed targets and leave the staging capacity gate open. [Performance baseline and targets](architecture/lld/load-performance.md)

The rerun completed the load assertions. Hot-slot holds returned 12 successes and 84 expected conflicts with zero errors and p95 of 318 ms. Concurrent 5 km and 50 km search p95 remained above 500 ms at 667 and 556 ms. Availability with 24 courts measured 1,543 ms, and distinct-court holds measured 6,376 ms. The large variation between local runs leaves the staging capacity gate open.

## Defects and release disposition

| Severity | Finding | Disposition |
| --- | --- | --- |
| High | SEC-01 password endpoints accepted repeated valid-format requests without an application budget | Added a PostgreSQL-backed source and normalized-email budget before password work. Both endpoints return the same 429 ProblemDetail shape on exhaustion. Trusted proxy handling, ingress rate limiting and administrator authentication remain staging gates. |
| High | Critical launch evidence remains open | Public launch is on hold pending the applicable product and staging dispositions. These include provider payment and refund evidence, walk-in and settlement scope, recovery and load targets, and supported client scope. [Release gates](MASTER-TEST-PLAN.md#untested-business-risks-and-acceptance-scenarios) |
| Medium | A disposable PostgreSQL connection timed out during resilience fixture startup | Classified as a local test infrastructure failure because Flyway could not obtain a connection before the scenario started. |
| High | Browser regression remains open | Chromium had an aborted sign-in request. Chrome returned HTTP 200 for login and rendered the account page after the assertion deadline. The owner scenario exceeded its overall timeout. A complete browser pass on the repaired revision is still required. |
| Medium | Recovery, scheduler coordination and contended quote checks failed on the full attempt | Each passed a targeted rerun. The full Maven attempt remains failed and staged load evidence remains open. |
| Low | Initial frontend chunk exceeded the Vite warning threshold | Build succeeded. Record bundle size as a performance follow-up. |

## Follow-up regression

- The browser harness builds the frontend before starting the preview server. This removes development compilation from the journey deadlines. Browser assertions and journey execution have separate deadlines from production HTTP requests.
- Availability reads venue hours and closures once per local date within the repeatable-read transaction. It prices cells using the public court and enabled sports already resolved in that transaction. Court-specific exceptions, blocking claims and prices apply independently.
- Distance-only discovery without price bounds now calculates exact PostGIS distance and pages eligible venues before reading indicative prices. Price filters and sorts still evaluate prices before pagination.

The final full run used the Maven command above, with an isolated dependency cache, a disposable PostgreSQL 17/PostGIS fixture, Mailpit, Redis, direct WSL fixture routing and Chrome. The frontend passed lint, formatting, type checking and 40 Vitest tests. The production build succeeded as part of the browser harness.

| Gate | Final full run |
| --- | --- |
| Backend unit, architecture and API contracts | 53 passed |
| Clean migration, identity, availability and search integration | 86 passed |
| Booking concurrency and payment/operations | 5 concurrency and 33 payment/operations tests passed |
| Browser regression | All three Chrome Playwright checks passed against the production build |
| Resilience | One error during startup. The restartable fixture binds its database port to Docker-host loopback, and the direct WSL route could not reach it. Flyway stopped before the restart assertions. |
| Load correctness | Passed. The hot-slot workload recorded 12 successful holds, 84 expected conflicts and zero errors. |
| Full Maven build | Failed with 126 of 127 Failsafe tests passing because of the resilience fixture error |

The final revision passed resilience on a separate loopback run with `mvn -o -B -ntp -Pci-migrations "-Dit.test=BookingResilienceIT" -Dplayslot.resilience=true -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false verify`. Maven reported one integration test passed and build success.

| Workload | Final p95 | Proposed p95 | Result in this run |
| --- | --- | --- | --- |
| Search, 5 km with eight clients | 638 ms | 500 ms | Above target |
| Search, 50 km with eight clients | 172 ms | 500 ms | Within target |
| Availability, 3 courts | 177 ms | 300 ms | Within target |
| Availability, 24 courts | 10,160 ms | 300 ms | Above target |
| Quote, distinct courts | 266 ms | 500 ms | Within target |
| Hold, distinct courts | 302 ms | 500 ms | Within target |
| Hold, hot slot | 287 ms | 500 ms | Within target |

The first follow-up run measured 444 ms at 5 km and 186 ms at 50 km. The shorter-radius search measurements crossed the proposed target in opposite directions. The large availability request still issues per-court reads and has substantial tail latency. The capacity gate requires a repeatable result in an approved staging workload. The public release remains on hold pending that evidence and the other outstanding launch dispositions.

## Venue availability batching and distance search

Venue availability now fetches inventory, active claims, court exceptions, grid durations and effective price revisions in batches scoped to the selected courts. PostgreSQL reads share the existing repeatable-read transaction. Empty court exceptions remain distinguishable from absent exceptions, and a single-court date request can still use the versioned Redis projection. Booking writes retain their database locking and overlap checks.

Distance-only first pages without price filters probe an inner radius. The query uses exact PostGIS distance and the normal eligibility filters. It accepts the inner result only when an extra eligible venue ranks strictly inside the rounded cutoff. Otherwise the original requested radius supplies the page. Cursor requests use the original radius.

The first isolated load run, before the inner-radius search change, measured 546.0 ms p95 for 5 km search and 305.6 ms for 24-court availability. PostgreSQL recorded 96 batched inventory reads and 96 batched pricing reads for 96 large-venue requests. The existing eight-client fixture asserts 288 slots in warm-up responses and requires HTTP 200 throughout the read workload.

### 21 December 2026 regression

The full run used `mvn -o -B -ntp -Pci-migrations -Dplayslot.e2e=true -Dplayslot.resilience=true -Dplayslot.performance=true clean verify` with disposable PostGIS, Mailpit and Redis on Windows and WSL. The same frontend commands listed above passed lint, formatting, TypeScript, production build and 40 Vitest tests.

| Gate | Result |
| --- | --- |
| Backend unit, architecture and API contracts | 53 passed |
| Full backend integration and browser suite | 121 of 127 passed. Resilience got HTTP 503 on the initial quote. The browser customer and mobile checks passed, and the owner check timed out after approval. Four identity and catalog integration cases hit HTTP timeouts involving Mailpit or registration and login. |
| Load correctness | Passed. 12 hot-slot holds succeeded, 84 returned the expected conflict, and zero returned unexpected errors. |
| 5 km search p95 | 624.9 ms against a target below 500 ms |
| 24-court availability p95 | 1,032.8 ms against a target below 300 ms |

The final isolated run used the same Maven profile with `-Dit.test=PerformanceBaselineIT -Dplayslot.performance=true -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false clean verify` and direct WSL database routing. Maven passed. Search was 662.3 ms p95, and 24-court availability was 310.1 ms p95. Both read workloads returned HTTP 200 for all 96 measured requests. Hot-slot holds again produced 12 successes and 84 expected conflicts.

In that isolated run PostgreSQL averaged 38.25 ms for the 5 km search statement, 2.34 ms for the batched slot statement and 0.83 ms for the batched pricing statement. These are SQL means. The HTTP p95 gates remain open, and the full regression requires a clean run.

## Request timing profile

The load test now emits `PERF-SERVER` alongside client HTTP and PostgreSQL timings. The test-only servlet filter measures the time it spends processing each request. The eight-client request counts, payload assertions, HTTP deadlines and hot-slot invariants are the same as the earlier runs.

```text
mvn -o -B -ntp -Pci-migrations "-Dit.test=PerformanceBaselineIT" -Dplayslot.performance=true "-DargLine=-XX:StartFlightRecording=filename=target/ps100-load.jfr,settings=profile,dumponexit=true" clean verify
jfr print --events jdk.SocketRead,jdk.SocketWrite,jdk.GarbageCollection,jdk.SafepointBegin target/ps100-load.jfr
```

| Workload | Client p95 | Servlet p95 | Target |
| --- | ---: | ---: | --- |
| Concurrent 5 km search | 5,085.9 ms | 5,061.1 ms | Below 500 ms |
| Concurrent 24-court availability | 158.9 ms | 76.6 ms | Below 300 ms |

Both workloads returned HTTP 200 for all 96 measured requests. The recording included a 2,114 ms safepoint-begin event and simultaneous PostgreSQL socket reads lasting roughly 1.1–1.5 seconds on multiple request workers. These events show runtime and database I/O stalls during the benchmark. The timing aggregates alone cannot attribute each search outlier to a specific event.

The same-host comparison ran the existing `PerformanceBaselineIT` in the cached Java 21 Maven Linux image with host networking and disposable PostgreSQL. It stopped on an HTTP transport failure during the first search warm-up. This attempt supplied no comparable p95.

The subsequent full Windows regression used `mvn -o -B -ntp -Pci-migrations -Dplayslot.e2e=true -Dplayslot.resilience=true -Dplayslot.performance=true clean verify` with the timing filter and without Flight Recording. All 53 Surefire tests and 126 of 127 Failsafe tests passed, including resilience and load correctness. Chrome failed to launch for the customer scenario. The mobile keyboard and owner journeys passed. The isolated frontend retry passed all 40 Vitest tests, ESLint, Prettier, TypeScript and the production build.

| Full regression workload | Client p95 | Servlet p95 | Target |
| --- | ---: | ---: | --- |
| Concurrent 5 km search | 510.1 ms | 492.4 ms | Below 500 ms |
| Concurrent 24-court availability | 363.3 ms | 204.4 ms | Below 300 ms |

All 96 measured requests succeeded in each workload. Hot-slot booking returned 12 successes and 84 expected conflicts, with zero unexpected errors.

The browser harness passed all three Chrome journeys on a separate run with direct WSL fixture routing. The Maven invocation selected `-Dit.test=CustomerJourneyIT -Dplayslot.e2e=true` with the `ci-migrations` profile and returned build success. The original full run still records the Chrome launch failure.

A final isolated run selected `-Dit.test=PerformanceBaselineIT -Dplayslot.performance=true "-DargLine=-XX:ActiveProcessorCount=4"` with the `ci-migrations` profile and direct WSL database routing. The JVM received the smaller processor count while the workload retained eight clients. Maven and all load correctness assertions passed. Search reached 5,457.8 ms client p95 and 5,449.4 ms servlet p95. Availability reached 344.6 ms client p95 and 185.2 ms servlet p95. The processor-count experiment failed both latency targets. The performance release gates remain open.
