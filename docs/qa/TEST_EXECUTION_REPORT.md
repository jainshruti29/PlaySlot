# Test execution report

## QA-000 preparation

**Components** Repository, requirements, architecture, source and migration inventory, frontend, OpenAPI, tests, CI and Compose definitions.

**Preconditions** Clean `main` at `9d86215`. Read-only inspection and dedicated local branch creation authorized.

**Cases executed** None. Preparation checks inventoried artifacts and host tools. Functional counts are 0 passed, 0 failed, 0 blocked and 17 not executed. The readiness of individual test cases will be confirmed with the isolated fixture.

**Actual evidence** `git status --short --branch`, `git log -8 --oneline`, `git --version`, `java -version`, `node --version`, repository reads and searches completed successfully. The initial PowerShell CIM query reported access unavailable, and the runtime API returned Windows x64 build 26200. `git switch -c qa/production-validation 9d86215` exited 0. Maven, npm and Docker were absent from direct command lookup. No application test commands were executed.

**Defects and impact** No new product defect confirmed. Historic release risks are listed in the [defect register](DEFECT_REGISTER.md).

**Documentation verification** All ten requested files were present. The local link-path check exited 0. This check did not validate URL fragments or execute application scenarios.

**Remediation and verdict** Confirm existing tooling, then obtain approval for the controlled execution phase. QA planning is ready. Application readiness is pending.

## Required execution entry

Record task ID, revision, components, prerequisites, fixture and case IDs, passed/failed/blocked/not-executed counts, UTC start and end, actual commands and exit codes, redacted evidence paths, expected and observed results, defect IDs, severity, business impact, remediation and verdict. Record failed attempts and retries as separate executions.

## QA-010 build, migration and API contract checks

**Components and preconditions** Java 21 and Maven 3.9.7, existing Node and frontend dependencies, and disposable PostgreSQL 17/PostGIS and Mailpit on the WSL Docker engine. The CI database was created from `template0` as `playslot_ci`, with generated fixture credentials and synthetic data. The runner used a temporary backend snapshot, an isolated copy of the Maven cache, a temporary loopback Docker API relay, and the WSL interface for fixture connections. Test credentials and mail contents are excluded from the report.

| Check | Actual invocation | Evidence and result |
| --- | --- | --- |
| Backend and clean migration | `mvn -s <temporary-settings> -o -B -ntp -Dmaven.repo.local=<isolated-cache> -Pci-migrations -Dplayslot.openapi=<absolute-openapi> -Dit.test=FlywayMigrationIT clean verify` | Exit 0. 53 Surefire and 86 Failsafe tests passed. Zero skipped. Flyway logged `Successfully applied 38 migrations to schema "flyway", now at version v38`. |
| OpenAPI and HTTP contracts | `OpenApiContractTest` and `ApiConventionsTest` included in Surefire above | 3 route/schema checks and 9 HTTP convention checks passed. Covered versioned operations, schema references, cursor bounds, representative response shapes, auth errors, redaction, UTC and correlation IDs. |
| Frontend build | `node node_modules/typescript/bin/tsc --noEmit` followed by `node node_modules/vite/bin/vite.js build` | Exit 0. Vite built 992 modules. The main chunk measured 584.69 kB before gzip and 180.51 kB compressed. Vite warned above its 500 kB threshold. |
| Populated upgrade | `mvn -s <temporary-settings> -o -B -ntp -Dmaven.repo.local=<isolated-cache> -Pci-migrations -Dplayslot.openapi=<absolute-openapi> -Dit.test=QaPopulatedUpgradeIT -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false verify` | Exit 0. One Failsafe test passed, zero skipped. Flyway applied V1–V37, then applied exactly V38 with the fixture row present. Validation passed and the changed catalog row and support-case table were verified. The separate invocation selected the upgrade case. The preceding build already executed Surefire. |

**Evidence locations** Maven XML and text reports are under `target/surefire-reports` and `target/failsafe-reports` in the temporary snapshot `playslot-qa010-c9722af04e6d49c1bde75055e1da21df`. The table retains redacted log excerpts. Frontend output was captured in the command session.

**Defect and impact** Reproduced the frontend bundle warning as QA-010-D01. The build succeeded. Mobile load-time impact remains unmeasured. [Defect register](DEFECT_REGISTER.md)

**Counts and verdict** 140 automated tests passed, 0 failed, 0 blocked and 0 skipped within the selected suites. Both frontend build checks passed separately. Backup restore, rollback, and upgrade coverage for populated booking, payment and audit graphs are three migration-related checks marked NOT EXECUTED. Browser, concurrency, security scanning, performance and UAT remain in their own QA phases. QA-010 passes for the executed build, migration and sampled contract scope. Public release readiness remains on hold.

## PS-QA-001–060 independent QA campaign

The [campaign register](PS-QA-CAMPAIGN.md) records each task, the applicable evidence, task status and configuration or scope blockers. It includes separate attempts for runner failures and successful retries. Passing subsets include 53 backend unit and contract tests, five PostgreSQL booking-concurrency tests and 40 frontend tests. The synthetic database backup and restore completed successfully. The final release verdict is **HOLD**.

## Isolated Flyway and API regression repeat

PS-QA-004, PS-QA-007, and PS-QA-012–033 (covered cases only), application baseline 9d86215. Cached Maven 3.9.7 ran on Java 21 with disposable PostGIS and Mailpit. Invocation `mvn -o -B -ntp -Dmaven.repo.local=/work/repository -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dit.test=FlywayMigrationIT clean verify` exited 0. Surefire passed 53 and Failsafe passed all 86 selected cases. Zero failures, errors or skips. The earlier concurrent schedule update and expiry worker failures did not reproduce in this isolated run. The checkout does not supply a Maven Wrapper entry point. A separate full regression and browser run remain required. [Campaign register](PS-QA-CAMPAIGN.md)

## Application-schema recovery attempt

PS-QA-056 used a PostgreSQL 17/PostGIS container with networking disabled. It created separate source and restore databases from `template0` and applied 38 repository migration SQL files with `psql -X -qAt -v ON_ERROR_STOP=1` in version order. This checks the schema used in the restore exercise. The Flyway lifecycle has separate evidence above.

Two initial fixture transactions exited 3. The database rejected an incomplete booking aggregate and a missing inventory gate timestamp. After fixing fixture data only, the bounded runner printed that all 38 migration files had applied and exited 124 at the 300-second deadline. The command used `pg_dump -Fc` and `pg_restore --exit-on-error` after data setup. It emitted no final joined validation result or durations. The earlier small synthetic restore remains the only passing restore evidence. Full application recovery remains unverified.

## Isolated payment and operations attempt

PS-QA-035–040, application baseline 9d86215. `mvn -o -B -ntp -Dmaven.repo.local=/work/repository -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=PaymentSchemaIT clean verify` exited 1. Failsafe recorded 33 errors and zero passed, failed assertions or skipped cases. A Spring context startup failure in the mail health contributor prevented assertions. The Surefire selector excluded unrelated unit tests, which ran in the separate verified suite. [PS-QA-D07](DEFECT_REGISTER.md#regression-findings-pending-isolation)

### Application-schema recovery passed

The final isolated retry exited 0 within the 480-second cap. The source and restore each contained 55 application tables after restore. The booking, item, active inventory claim, hold and payment order seeded successfully. A joined query matched the customer ownership and the booking and order totals of 12,345 paise between source and restore. `pg_dump -U postgres -Fc -f /tmp/qa.backup qa_source` completed in 3,217 ms. `pg_restore -U postgres --exit-on-error -d qa_restore /tmp/qa.backup` completed in 20,124 ms. Both databases were disposable. These timings apply to this synthetic dataset. Production-sized recovery and approved RPO/RTO remain separate release gates.

### Payment and operations assertion retry passed

The same PaymentSchemaIT selector reran with `-Dmanagement.health.mail.enabled=false` and `MANAGEMENT_HEALTH_MAIL_ENABLED=false`. Exit 0. Failsafe passed all 33 cases with zero failures, errors and skips. The override disabled the failing Actuator probe in the disposable runner. Mailpit delivery remained exercised. Payment edges were test providers. The first attempt and PS-QA-D07 remain open evidence for the default test startup path. Assertion coverage included order totals, verified capture, late capture racing expiry, refund and reconciliation behavior, Mailpit and notification retries, support access, approval and reporting.

## Chrome desktop integrated browser run

PS-QA-041–046, application baseline 9d86215. Windows Java 21 and Maven 3.9.7 used an isolated source and cache snapshot, a loopback Docker relay, disposable Testcontainers PostGIS and the existing Chrome installation. The first Windows invocation exited 1 before test discovery because a Maven property was split by PowerShell. The corrected invocation used quoted property arguments and ran `mvn -o -B -ntp -Dmaven.repo.local=<isolated-cache> -Pci-migrations -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=CustomerJourneyIT -Dplayslot.e2e=true -Dmanagement.health.mail.enabled=false clean verify`.

Exit 1. Failsafe ran one harness case, which failed with Playwright exit 1. The retained Chrome desktop customer trace shows registration reached the sign-in screen and the customer registration accessibility and keyboard-focus checks were reached successfully. After sign-in submission, Playwright waited 30 seconds for the Sign out control and did not find it. The run produced a trace, screenshot and error context under the ignored frontend test-results directory. Full customer checkout, owner and administrator journey acceptance, mobile and non-Chrome evidence remain open.

## PS-QA-059 remediation regression

The QA branch began at `4e1232a`. A clean disposable Linux Node 24 run used the committed lockfile. `npm ci --no-audit --no-fund` added 303 packages. `npm run lint`, `npm run format:check`, `npm test -- --maxWorkers=2`, `npm run typecheck`, and `npm run build` all exited 0. Vitest passed all 40 cases in 10 files, including the five previously failing cases. No assertion was weakened, and no frontend business logic change was needed for this result. The Vite bundle-size warning persisted.

The browser harness now checks fixture login against the running backend and separately asserts the customer login response from Chrome before checking the signed-in UI. The payment integration mock retains its concrete mail sender type so Spring Boot can initialize the default mail health contributor. Database changes preserve exact search inclusion after a conservative geographic prefilter and bound the slot query on the indexed start time.

### Backend, browser and performance results

- Backend `mvn -o -B -ntp -Dmaven.repo.local=/work/repository -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dplayslot.resilience=true clean verify` exited 1. Surefire passed all 53. Failsafe recorded 126 passed, 1 failed, 0 errors and 2 opt-in skips. All 33 payment cases passed with the concrete mail sender mock and without a global mail health override. Booking concurrency, resilience, the populated migration upgrade and the new exact-distance boundary case passed. The normalized-email rate-limit case expected HTTP 429 and received 200. Its test now fixes the application clock during the assertion sequence so a 15-minute wall-clock boundary cannot split the requests.
- The Chrome `CustomerJourneyIT` rerun exited 1. The trace recorded registration HTTP 202 and login HTTP 200. The browser's authenticated profile request aborted, and the harness reached its aggregate deadline. The harness now checks the authenticated profile directly during fixture setup, records browser output to a separate log and budgets for all three existing test deadlines. The browser release gate remains open.
- The separate `PerformanceBaselineIT` run completed with exit 0 and zero HTTP errors. Eight-client p95 was 704.9 ms for 5 km search and 4,877.7 ms for 24-court availability. Both release thresholds failed. The 24-court median was 93.5 ms. The shared-slot test preserved one successful hold per round, with 12 successes and 84 expected conflicts.

Release decision remains **NO-GO**.

### Focused rate-limit retest

The disposable PostGIS rerun selected only the previously failing rate-limit method with `-Dit.test=FlywayMigrationIT#limitsPasswordEntryByNormalizedEmailAndResetsTheWindow`. Compilation and Failsafe test discovery succeeded. The runner reached its 480-second deadline and exited 124 before an assertion result was reported. The clock change remains unverified by execution.

### Final Chrome rerun

The isolated Chrome runner used `mvn -o -B -ntp -Dmaven.repo.local=<isolated-cache> -Pci-migrations -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=CustomerJourneyIT -Dplayslot.e2e=true clean verify`. The direct login and profile preflight passed. Playwright ran three scenarios and exited 1 with one pass and two failures. The mobile keyboard menu and skip link passed. The customer journey timed out while navigating to registration. The owner and administrator journey stopped when the fixture account login POST exceeded 40 seconds. Maven exited 1. The retained log and traces are in ignored test output. Integrated booking and approval remain unverified.

## Follow-up blocker regression

The follow-up used the QA branch at 74cbdcc and disposable local services. Availability computes the date bounds once per request and avoids sorting all price cells to find the date range. Distance search materializes only venue IDs and exact distances before retrieving details for the selected page. Browser navigation waits for the DOM and then checks the UI. The other-owner fixture login connects directly to the disposable backend. Customer and owner UI login still run through the frontend proxy.

Frontend ESLint, Prettier, Vitest, TypeScript and the Vite production build all exited 0. Vitest passed 40 cases across 10 files. The Vite main-bundle warning remained.

Backend `mvn -o -B -ntp -Dmaven.repo.local=/work/repo -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dplayslot.resilience=true clean verify` exited 1. Surefire passed all 53. Failsafe recorded 119 passed, 1 failed, 3 errors and 2 opt-in skips. The normalized-email login checks reached HTTP 429 with AUTH_REQUEST_LIMIT before the test timed out during a later duplicate-registration request. The complete login-window reset and registration-rate sequence remains unverified. Mailpit verification did not receive its expected code. Booking concurrency stopped during PostGIS startup. Booking resilience stopped initializing JPA after the database interruption. All 33 payment integration cases passed. The concurrency fixture now uses the same three-minute container startup allowance as the neighboring PostGIS suites.

The focused Maven run selected `BookingConcurrencyIT,CustomerJourneyIT` and exited 1. All five booking-concurrency tests passed. Playwright passed the customer booking, payment and cancellation journey and the mobile keyboard test. The owner and administrator case timed out on the owner browser's login response, before administrator verification. The direct fixture login returned HTTP 200. The owner helper now stays on the sign-in page after registration, avoiding a redundant navigation.

The standalone benchmark rerun exited 0 with zero HTTP errors. The 24-court availability gate passed at 276.8 ms p95. Concurrent 5 km search failed at 4,882.3 ms p95. Release remains NO-GO. [Performance evidence](PERFORMANCE_TEST_REPORT.md#standalone-blocker-retest)

### Final owner and administrator retest

The targeted Maven `CustomerJourneyIT` rerun with `-Dplayslot.e2e=true` exited 1. Chrome passed two of three scenarios. The customer booking journey and mobile keyboard case passed again. The owner scenario passed login, onboarding and administrator approval. It failed after the approval refresh POST aborted without an HTTP response and the browser returned to sign-in. Venue creation, publication and calendar acceptance remain open. The trace showed successful profile reads for both actors before the refresh abort.

## Approval, registration and search follow-up

The owner approval check reloads the authenticated profile through the current bearer session. It can pick up live role grants without rotating the refresh token. A failed profile read leaves the existing session intact and shows a retryable error on the approval screen. Expired bearer tokens still use the existing authenticated retry path. Login-window and registration-limit assertions now run as separate fixed-clock integration cases. Password hashing and the rate-limit policy are unchanged. Distance-first discovery uses a smaller inner probe at 5 km, with the exact-distance and rounded-boundary checks and full-radius fallback preserved.

Windows frontend lint, formatting, Vitest, TypeScript and the production build all exited 0. Vitest ran 41 tests across 10 files, including the new live-role reload and transient-failure case. The Vite bundle-size warning persisted.

The Flyway and API integration suite passed all 88 cases. The fixed-clock normalized-login limit and login-window reset passed, and the new independent duplicate-registration case passed through HTTP 429 for the normalized email. All five booking-concurrency tests passed. The first populated-upgrade fixture failed to start PostGIS. The fixture's startup allowance was aligned with the other Testcontainers cases for a targeted rerun.

Backend `mvn -o -B -ntp -Dmaven.repo.local=/work/repo -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dplayslot.resilience=true clean verify` exited 1. Surefire passed 53. Failsafe recorded 127 passed, 0 assertion failures, 1 PostGIS startup error and 2 opt-in skips. Besides Flyway and concurrency, booking resilience and all 33 payment cases passed. The first benchmark segment reached its 750-second runner deadline and exited 124 without p95 data.

The targeted populated-upgrade and Chrome Maven run exited 1 overall. The populated-upgrade case passed after the fixture startup allowance change. Chrome passed the customer and mobile keyboard cases. The owner scenario reached venue setup and weekly operating hours after successful approval and profile reload. The weekly-hours axe assertion detected low contrast on the closing weekday menu. The accessibility test now waits for that listbox to close before checking the form. The closure check retains the existing axe assertion.

The independent eight-client benchmark exited 0 with no HTTP errors. Search p95 was 341.4 ms and 24-court availability p95 was 104.3 ms. Both passed their thresholds in this run. Shared-slot holds recorded 12 successful reservations and 84 expected conflicts. [Performance report](PERFORMANCE_TEST_REPORT.md#revised-5-km-probe-retest)

### Chrome confirmation

The final targeted `CustomerJourneyIT` Maven verify with `-Dplayslot.e2e=true` exited 0. Failsafe passed the browser harness. Playwright passed all three scenarios. The owner completed approval, venue publication, and the private calendar workflow. The weekly-hours accessibility checkpoint passed after waiting for the weekday listbox to close. The customer booking, payment and cancellation flow and mobile keyboard navigation also passed.

### Combined backend confirmation attempt

A fresh disposable PostGIS and Mailpit run repeated `mvn -o -B -ntp -Dmaven.repo.local=/work/repo -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dplayslot.resilience=true clean verify` after the upgrade fixture change. The runner exited 124 at its 1,450-second deadline. It had reported 53 passing unit and contract tests, five passing booking-concurrency tests, one passing populated-upgrade test and one opt-in benchmark skip. The remaining integration cases did not report a final result in this attempt. The prior complete run and successful focused retests remain separate evidence. A single clean combined backend run remains unverified.

## PS-QA-059 full backend regression and remediation

The QA branch began at `e944fa3`. Maven 3.9.7 and Java 21 ran in a disposable container against PostgreSQL 17/PostGIS and Mailpit. The command was `mvn -o -B -ntp -Dmaven.repo.local=/work/repo -Pci-migrations -Dplayslot.openapi=/source/docs/architecture/lld/openapi.yaml -Dplayslot.resilience=true clean verify`. The initial invocation exited 1. Surefire passed all 53. Failsafe recorded 124 passed, 1 failed, 3 errors and 2 opt-in skips. Booking concurrency, populated upgrade and all 33 payment cases passed.

| Case | Observed first-run result | Remediation under verification |
| --- | --- | --- |
| Concurrent password reset | Both requests returned HTTP 500. The application logged data-integrity violations without naming the constraint. | Preserve the database timestamp invariant if the application clock moves backwards. Add a controlled backward-clock variant while keeping the concurrent single-use and session-revocation assertions. The first run does not establish which constraint caused its errors. |
| Pricing and customer checkout integration | Each timed out in an HTTP registration or login helper. | Allow 30 seconds for the test JSON request. Status, pricing and reservation assertions are unchanged. |
| Booking resilience | Application fixture startup failed during V7 because a PostgreSQL read exceeded the JDBC timeout. | Give Flyway its own startup connection and read timeouts. Preserve the shorter application datasource timeouts used by the outage scenario. |

The original combined-run evidence is under ignored `backend/target/qa-full-signed-32a3a931/`. The browser and load cases are separately enabled and were skipped by this backend command. Their latest prior results remain in the reports.

The first post-change attempt exited 1 before Maven because the WSL Docker socket was unavailable. After starting the existing Docker service, three offline runner attempts exited 1 at Maven model resolution. They executed zero tests. The cache held the required artifacts under different Maven repository IDs. Logs are in `backend/target/qa-full-retry-1798198392/`, `backend/target/qa-backend-1798198898/`, and `backend/target/qa-verified-1798199260/`.

With the repository IDs normalized in the disposable cache copy, the full command ran to completion in 15:16 and exited 1. Surefire passed 53. Failsafe passed 128, reported one error and skipped the two opt-in harnesses. Both password-reset clock variants and the earlier pricing, checkout and resilience failures passed. The only error came from a fixture SQL update in `partnerReservationsRequireActiveMembershipAndScopeDetailsToTheVenue`. PostgreSQL rejected the revocation timestamp because it preceded the membership's creation timestamp. The fixture now keeps both timestamps at or after the previous update. Its authorization assertions remain in place. Evidence is under `backend/target/qa-complete-1798199634/`.

The final full run used the same command on fresh disposable fixtures after the membership fixture correction. Maven exited **0** in **12:55**. Surefire passed all **53** tests. Failsafe reported **129 passed, zero failures, zero errors and two skips**. All 89 Flyway and API integration cases passed, including both password-reset variants and the owner reservation membership case. Five booking-concurrency cases, the populated upgrade, the restart and outage resilience case, and all 33 payment cases passed. The opt-in browser and performance harnesses were not executed in this backend run. Maven log and XML reports are under `backend/target/qa-final-backend-1798202151/`. **Verdict — backend regression passed.**
