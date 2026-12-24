# PS-QA campaign register

The 60 tasks track independent validation on `qa/production-validation`. Earlier QA-010 results are identified as prior evidence. A partial result does not close the task.

| Task | Scope | Status | Evidence or dependency |
| --- | --- | --- | --- |
| PS-QA-001 | Repository completeness audit | Partial | Indexed all 100 implementation IDs against baseline commit subjects and paths. Behavioral reconciliation remains open. |
| PS-QA-002 | Development environment verification | Partial | Java, Node, Git, Maven and WSL Docker verified. npm executable resolution and isolated service route checks remain. |
| PS-QA-003 | Infrastructure testing | Partial | QA-010 verified PostGIS and Mailpit. Disposable Redis read/write and TTL passed. Wider restart checks remain. |
| PS-QA-004 | Clean backend build | Blocked | No repository Maven Wrapper entry point. QA-010 passed through cached Maven 3.9.7. |
| PS-QA-005 | Clean frontend build | Completed | Fresh Linux install, lint, format, 40 tests, type check and production build passed. |
| PS-QA-006 | Full application startup | Partial | Spring Boot and real PostGIS served the measured HTTP baseline. Frontend browser startup and invalid-configuration matrix remain. |
| PS-QA-007 | Architecture compliance testing | Partial | QA-010 passed 12 module boundary tests. Design and transaction review pending. |
| PS-QA-008 | Backend code quality audit | Partial | Backend unit and module boundary suites ran. Manual quality review remains. |
| PS-QA-009 | Frontend code quality audit | Partial | Fresh ESLint and Prettier checks passed. Manual frontend review pending. |
| PS-QA-010 | Test quality and coverage audit | Blocked | No configured backend or frontend coverage reporter located. |
| PS-QA-011 | Configuration and dependency audit | Partial | Offline actionlint passed. Pinned OSV scan reported no issues across 329 frontend lockfile packages. Maven inventory remains unverified. |
| PS-QA-012 | Database migration testing | Partial | Isolated repeat passed all 86 Flyway integration cases. Earlier populated catalog upgrade passed. Broader upgrade evidence remains pending. |
| PS-QA-013 | Database integrity testing | Partial | QA-010 Flyway integration suite passed constraint scenarios. Case-by-case mapping pending. |
| PS-QA-014 | Database transaction testing | Partial | Five PostgreSQL concurrency cases passed. Wider rollback and isolation coverage remains. |
| PS-QA-015 | REST API contract testing | Partial | QA-010 passed 3 OpenAPI and 9 HTTP convention tests. Exhaustive route-behavior matrix pending. |
| PS-QA-016 | API negative and boundary testing | Partial | QA-010 covered representative invalid pagination, fields and safe errors. Expanded matrix pending. |
| PS-QA-017 | Database query and data lifecycle testing | Partial | Isolated suites covered stable paging, exact paise and historical inventory. Benchmark recorded query statistics. Deletion and comprehensive query-plan matrix remain. |
| PS-QA-018 | Registration and authentication testing | Partial | Prior QA-010 real database suite passed registration, login, invalid inputs and session checks. |
| PS-QA-019 | Authorization and ownership testing | Partial | Prior QA-010 real database suite passed representative role and ownership assertions. |
| PS-QA-020 | Profile and account recovery testing | Partial | Prior QA-010 verified Mailpit email verification, password reset, expiry and authorized profile updates. |
| PS-QA-021 | Venue onboarding and approval testing | Partial | Prior QA-010 verified independently authorized owner and venue approval with audit history. |
| PS-QA-022 | Sports, court and media testing | Partial | Isolated Flyway suite passed sports administration, multi-court configuration, media upload and scoped reads. Full oversized upload and history matrix remains. |
| PS-QA-023 | Geospatial search testing | Partial | Prior QA-010 verified PostGIS distances, exact radius, publication, filtering and stable paging. |
| PS-QA-024 | Location and map provider testing | Partial | Current backend units passed four location-provider adapter cases. Live provider remains untested. |
| PS-QA-025 | Slot generation testing | Partial | Prior QA-010 verified overnight slot regeneration, closure behavior and deduplication. |
| PS-QA-026 | Availability accuracy testing | Partial | Benchmark verified 36 and 288 cells for three- and 24-court fixtures. Isolated Flyway suite verified owner controls and reservation preservation. Full lifecycle matrix remains. |
| PS-QA-027 | Pricing engine testing | Partial | Prior QA-010 verified scoped pricing, local precedence and price constraints. |
| PS-QA-028 | Booking functional testing | Partial | Isolated Flyway suite passed HTTP checkout and authorized booking reads. Browser journey remains unverified. |
| PS-QA-029 | Booking concurrency testing | Partial | Five real PostgreSQL concurrency cases passed. Wider traffic-pattern coverage remains. |
| PS-QA-030 | Multi-slot atomicity testing | Partial | Losing overlapping selection left no partial reservation or receipt in the real PostgreSQL test. |
| PS-QA-031 | Reservation hold and expiry testing | Partial | Real PostgreSQL test rejected confirmation during expiry and after resale. The expiry worker passed on the isolated repeat after failing in combined verification. |
| PS-QA-032 | Booking idempotency testing | Partial | Real PostgreSQL concurrent identical retries returned the same hold. |
| PS-QA-033 | Cancellation policy testing | Partial | Isolated Flyway suite passed cancellation policy, authorization, expiry and concurrent retry cases. |
| PS-QA-034 | Booking state-machine testing | Partial | Expiry, cancellation and claim consistency passed in isolated booking suites. Broader payment-backed states remain. |
| PS-QA-035 | Payment order and checkout testing | Partial | PaymentSchemaIT passed fake-provider order creation and stored-total checks. Windows tests passed checkout display states. Browser journey remains unverified. |
| PS-QA-036 | Webhook security and processing testing | Partial | PaymentSchemaIT passed raw-byte signature, account, replay, out-of-order and concurrent receipt cases. Exhaustive malformed-event matrix pending. |
| PS-QA-037 | Payment and booking consistency testing | Partial | PaymentSchemaIT passed verified capture, mismatched amount, failed delivery and late capture racing expiry. Remaining boundary and failure cases require explicit coverage. |
| PS-QA-038 | Refund testing | Partial | PaymentSchemaIT passed full and partial refunds, invalid records and timeout operation reuse. Complete callback and cumulative-refund matrix pending. |
| PS-QA-039 | Payment reconciliation testing | Partial | PaymentSchemaIT passed pending and inconsistent payment detection and refund-alert resolution. Concurrent reconciliation coverage remains. |
| PS-QA-040 | Notification and outbox testing | Partial | PaymentSchemaIT passed four Mailpit templates, deduplication, leases, retry exhaustion and payment or booking independence. SMS and restart matrix remains. |
| PS-QA-041 | Customer end-to-end testing | Completed | Chrome passed customer booking, fake payment, confirmation and cancellation. |
| PS-QA-042 | Owner end-to-end testing | Completed | Chrome passed approval, venue publication and the private calendar workflow. |
| PS-QA-043 | Administrator end-to-end testing | Partial | Chrome passed administrator approval in the owner journey. Wider administrator coverage remains open. |
| PS-QA-044 | Frontend error-handling testing | Partial | Windows Vitest passed representative conflicts and API errors. Clean Linux frontend remains red. |
| PS-QA-045 | Responsive and browser testing | Blocked | A later Chrome desktop journey reached sign-in and failed. Earlier smoke runs timed out. Browser and viewport matrix remains open. |
| PS-QA-046 | Accessibility testing | Partial | Chrome passed the mobile keyboard menu and skip link. The wider matrix remains open. |
| PS-QA-047 | OWASP application security testing | Partial | Isolated role, session and CORS cases passed. Frontend dependency scan found no issues. Deployed controls remain unverified. |
| PS-QA-048 | Session and API security testing | Partial | Prior QA-010 verified signed-session validation, refresh rotation and replay, expiry and cross-origin policy. |
| PS-QA-049 | Secrets and sensitive data audit | Partial | Tracked-tree and Git history scans found zero matches for selected markers. Binaries and logs remain outside this evidence. |
| PS-QA-050 | File upload and export security testing | Partial | CSV sanitization unit test passed. Upload type, size and decoding controls reviewed in source. Full upload API matrix remains. |
| PS-QA-051 | Privacy and audit testing | Partial | No privacy or deletion routes found in OpenAPI. Policy and behavior validation pending. |
| PS-QA-052 | Baseline performance testing | Completed | Standalone eight-client benchmark passed both gates at 341.4 ms and 104.3 ms p95. |
| PS-QA-053 | Load and stress testing | Blocked | The high stress tiers were infeasible with 616–946 MiB available in WSL. No stress assertions executed. |
| PS-QA-054 | Endurance and resource-leak testing | Blocked | No endurance run with the observed RAM and physical disk headroom. |
| PS-QA-055 | Infrastructure failure testing | Partial | BookingResilienceIT passed. Wider fault matrix remains. |
| PS-QA-056 | Backup and restore validation | Completed | Application-schema fixture restored all 55 application tables and matched booking ownership and payment totals. Production recovery targets remain separate. |
| PS-QA-057 | Business requirements and UAT validation | Blocked | Requires stakeholder acceptance and confirmed launch scope. |
| PS-QA-058 | Defect consolidation and triage | Completed | Findings have unique IDs, evidence, severity, priority, impact and remediation. Retesting and closure remain separate. |
| PS-QA-059 | Full regression testing | Failed | Combined Maven run had one fixture startup error. Targeted upgrade and rate-limit checks passed. Latest results are in the execution report. |
| PS-QA-060 | Final release-readiness recommendation | Completed | Conditional NO-GO published. Release authorization remains pending. |

## First-pass findings and evidence

- PS-QA-001 examined the baseline Git history, requirements, source route inventory, OpenAPI, migrations, tests and configuration. Of PS-001 through PS-100, 77 IDs appeared in baseline commit subjects. The other 23 need artifact-based reconciliation. A missing ID is a traceability gap and establishes no product verdict. Searches found no tracked native Android manifest or Gradle wrapper and no public API routes for reviews, payouts, settlements or data-deletion requests. Walk-in references occur in the booking data model and security configuration. The contract has no walk-in write operation. Verify these scope gaps with product before certification.
- PS-QA-002 ran `java -version`, `node --version`, `git --version`, cached `mvn.cmd --version`, WSL `docker version` and `docker compose version`. Observed Java 21.0.12.1, Node 24.24.0, Git 2.56.0.windows.4, Maven 3.9.7, Docker Engine 29.10.1 and Compose 5.8.1. Each tool probe completed successfully. A Node TCP bind probe found loopback ports 5432, 6379, 1025, 8025, 8082 and 5173 available, then released them. npm did not resolve directly or in the checked temporary cache.
- PS-QA-009 ran `node node_modules/eslint/bin/eslint.js . --max-warnings 0` and `node node_modules/prettier/bin/prettier.cjs --check .` from `frontend/`. Exit 0. Both static checks passed.
- PS-QA-049 ran a filename-only tracked-tree credential marker scan using `git grep -Il -E` against `HEAD`. Exit 1 meant zero matches. A tracked filename scan found zero candidate key or private environment filenames. Marker families covered private-key headers, selected GitHub tokens, AWS access-key IDs and live Razorpay key markers. History, ignored runtime data and packaged artifacts were outside this scan.

**This execution batch** recorded two passed frontend static checks, six successful tool probes, one successful port-probe command and one clean tracked-tree scan. No product behavior cases ran in this batch. The missing Maven Wrapper and coverage tooling block the specific checks described above. Scope leads require confirmation. No remediation was performed.

[QA-010 execution evidence](TEST_EXECUTION_REPORT.md#qa-010-build-migration-and-api-contract-checks) · [Defect register](DEFECT_REGISTER.md) · [Release readiness](RELEASE_READINESS_REPORT.md)

## Independent execution batch

Application baseline `9d86215` on `qa/production-validation`. The fixtures used real PostgreSQL 17/PostGIS, synthetic data and test-only provider settings. The Windows build reused installed frontend dependencies. The Linux build copied repository sources into a disposable container.

| Case | Command | Result |
| --- | --- | --- |
| Backend unit, architecture and API conventions | `mvn -o -B -ntp -Dmaven.repo.local=/work/repository -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dplayslot.resilience=true -Dplayslot.performance=true clean verify` | Surefire reported 53 passed, zero failed or skipped. Includes 12 module-boundary, 3 OpenAPI and 9 HTTP convention cases. |
| Booking contention | `BookingConcurrencyIT` in the same Maven invocation | Five passed with real PostgreSQL. |
| Populated upgrade repeat | `QaPopulatedUpgradeIT` in the same Maven invocation | One setup error. The mapped PostgreSQL endpoint refused the connection. Previous QA-010 isolated run passed. Classify this repeat as blocked by the fixture. |
| Frontend dependency install | `npm ci --no-audit --no-fund` in the disposable Node image | 303 packages installed. A later ESLint step exited 2 because the temporary snapshot omitted its configuration. |
| Frontend type check and build | `node node_modules/typescript/bin/tsc --noEmit` and `node node_modules/vite/bin/vite.js build` | Both exited 0. Reproduced QA-010-D01 at 584.69 kB for the main bundle. |
| Initial frontend suite | `node node_modules/vitest/vitest.mjs run` | Exit 1. Zero assertions ran. Temporary directory rename denied and seven worker starts timed out. |
| Recovery smoke | `pg_dump -Fc`, `pg_restore --exit-on-error` and a joined validation query | Exit 0. A synthetic booking and payment survived restore. The query returned the expected count, identifier and 12,345 paise. PostGIS extension creation succeeded. Dump 19.74 s, restore 14.79 s. Full PlaySlot schema, point-in-time recovery and RPO/RTO remain unverified. |
| Host capacity | `free -m`, `df -h /`, `nproc` in WSL and `Get-PSDrive C` on Windows | WSL had 1,858 MiB total, 616–946 MiB available, 1 GiB swap and eight visible CPUs. C: had about 7.0 GiB free. The WSL virtual disk capacity is separate from Windows physical free space. |

The 50- and 100-user tiers and endurance run were deferred given available memory and host storage. The recovery smoke establishes only database-tool operation and synthetic row integrity. No defects were remediated. Release verdict remains **HOLD**.


The Windows frontend retry set `TEMP` and `TMP` to an ignored repo-local directory and ran `node node_modules/vitest/vitest.mjs run --pool=threads --maxWorkers=2`. Exit 0. Ten files and 40 tests passed. The earlier sandbox attempt remains recorded as blocked. The retry preserved the test assertions.

## Final run results

| Run | Exit | Observed results |
| --- | --- | --- |
| Full Maven verify | 1 | Surefire passed 53. Failsafe recorded 74 passed, 3 failed, 50 errors and 1 skipped among 128. BookingConcurrencyIT passed 5. BookingResilienceIT passed 1. FlywayMigrationIT passed 68 with 2 failures and 16 errors. PaymentSchemaIT recorded 33 errors. The populated upgrade recorded 1 container-start error. |
| Corrected disposable Linux frontend | 1 | `npm ci --no-audit --no-fund` installed 303 packages. `npm run lint` and `npm run format:check` passed. `npm test -- --maxWorkers=2` reported 5 failures across discovery (2), slot selection (2) and booking (1). The command stopped before Linux type check and build. Windows separately passed all 40 frontend tests, type check and production build. |
| Real PostgreSQL/PostGIS recovery smoke | 0 | Synthetic booking and payment restored and matched. Full application data, RPO and RTO remain unverified. |
| Redis 7.4 smoke | 0 | Isolated container verified PING, SET, GET, EXPIRE and EXISTS. The first attempt expired its key before the read. Redis warned about host memory overcommit. |
| Playwright browser smoke | 1 on both runs | Vite preview with mocked API timed out on page load at 30 s. The isolated retry timed out launching Chrome at 45 s with external requests blocked. Edge, customer and owner journeys, and accessibility assertions remain unverified. |

The 3 Failsafe failures covered concurrent schedule updates, expiry workers and the HTTP performance baseline. Environment signals included PostgreSQL connection refusal and HTTP timeouts. Product causality requires isolated reproduction. The full invocation exited 1. Its redacted counts and classifications above are the retained evidence. No new p95 sign-off or release approval is available.

The task table distinguishes verified subsets from completed task acceptance. No application business logic was edited. See [defect triage](DEFECT_REGISTER.md) and [performance evidence](PERFORMANCE_TEST_REPORT.md).
