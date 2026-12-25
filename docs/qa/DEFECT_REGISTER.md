# Defect register

No new behavior defects were confirmed during QA-000. Historical findings below require independent reproduction.

| Candidate | Severity | Impact | Current evidence and closure criteria |
| --- | --- | --- | --- |
| QA-R01 | High | Discovery and availability may exceed release latency | Historical p95 misses. Reproduce on agreed fixture and record repeatable passing tails. [PS-100 evidence](../TEST-EXECUTION-PS-100.md) |
| QA-R02 | High | Public authentication protection depends on deployment controls | Repository budget exists. Validate ingress limits, trusted client address and administrator authentication. [Security review](../SECURITY-REVIEW.md) |
| QA-R03 | High | Required launch capabilities or proof of recovery may be incomplete | Determine walk-in, settlement, supported client and restore disposition against the master plan. [Launch gaps](../MASTER-TEST-PLAN.md#untested-business-risks-and-acceptance-scenarios) |

For confirmed defects record ID, revision, environment, case, reproducible steps, expected/actual, evidence, severity, business impact, recommended remediation and retest status. Critical means compromised security, money, data integrity or an unusable core operation. High means a major release requirement fails or lacks a viable workaround. Medium means material degradation with a workaround. Low means limited impact.

## QA-010 finding

| ID | Severity | Reproduction and evidence | Impact and recommended remediation |
| --- | --- | --- | --- |
| QA-010-D01 | Low · Open | Run the Vite production build from `frontend/` at application baseline `9d86215`. Exit 0. The initial JavaScript chunk was 584.69 kB before gzip and 180.51 kB compressed, exceeding Vite's 500 kB warning threshold. This reproduces the earlier warning. | A larger initial download can increase startup time on slower mobile links. Measure client startup, then split the initial bundle where the measurements justify it. No behavior remediation was performed. [Execution evidence](TEST_EXECUTION_REPORT.md#qa-010-build-migration-and-api-contract-checks) |

## PS-QA campaign triage

| ID | Severity | Evidence | Impact and remediation |
| --- | --- | --- | --- |
| PS-QA-D01 | Medium · Open | PS-QA-004 found no tracked Maven Wrapper entry point. The cached Maven 3.9.7 fallback compiled and ran the backend tests. | Fresh developers need a separately installed Maven toolchain. If the wrapper is an agreed requirement, check in a verified wrapper and validate from a clean checkout. |
| PS-QA-D02 | Medium · Open | PS-QA-010 found no configured JaCoCo or Vitest coverage reporter. | Coverage gates have no reproducible artifact. Agree thresholds and add pinned reporting in a separate change. |

The database port refusal, missing configuration in the temporary frontend snapshot and first Vitest sandbox errors are execution-environment issues. The Vitest retry passed. Launch scope gaps remain in QA-R03 until product disposition.

## Regression findings pending isolation

| ID | Severity | Evidence | Impact and recommended remediation |
| --- | --- | --- | --- |
| PS-QA-D03 | High · Open | Full Maven verify exited 1. Concurrent schedule update and expiry-worker assertions failed. HTTP and database fixture errors occurred in the same run. | Inventory and release gates remain unverified. Reproduce these cases on a healthy isolated PostgreSQL run before assigning a product cause. |
| PS-QA-D04 | High · Open | Fresh Linux Node container reported five discovery, slot-selection and booking test failures. Windows with a repo-local temp directory passed all 40. | Linux release regression gate is red. Reproduce failed cases in a quiet runner with recorded timezone and CPU limits. Diagnose selectors, timing and date handling from the resulting evidence. |
| PS-QA-D05 | High · Open | Approved HTTP baseline failed. No valid new p95 was reported. | Search and availability latency gates remain open. Rerun benchmark by itself against healthy fixtures. |
| PS-QA-D06 | High · Open | Both independent Playwright smoke attempts timed out before assertions. | Supported browser gates remain unverified. Rerun browser journeys using the Spring fixture on a healthy browser runner. |

**PS-QA-D03 isolated repeat** Both affected Flyway integration cases passed within the 86-case repeat. Keep the environment-sensitive regression finding open until a clean full run reproduces the passing result. [Isolated test evidence](TEST_EXECUTION_REPORT.md#isolated-flyway-and-api-regression-repeat)

| ID | Severity | Evidence | Impact and recommended remediation |
| --- | --- | --- | --- |
| PS-QA-D07 | High · Open | Isolated PaymentSchemaIT Maven execution exited 1 with 33 context errors before assertions. Boot's mail health contributor threw `IllegalArgumentException: 'beans' must not be empty`. | Default payment and operations integration verification is blocked. Align the isolated test configuration with the configured mail health contributor and verify the application health path separately. No production startup impact was established. |

PS-QA-D07 test-only retry bypassed the Actuator mail probe and passed all 33 existing integration cases. Reproduction under the default test configuration remains open.

**PS-QA-D05 standalone reproduction** Eight-client 5 km search measured 811.3 ms p95 and 24-court availability measured 412.6 ms p95. Both gates remain open. Shared-slot hold p95 reached 4,188.9 ms under expected conflicts. Profile the concurrent search and availability paths and repeat the benchmark after approved remediation. [Performance report](PERFORMANCE_TEST_REPORT.md#standalone-ps-qa-052-repeat)

## PS-QA-058 triage disposition

| Finding | Priority | Affected area | Disposition |
| --- | --- | --- | --- |
| PS-QA-D03 | P1 | Booking concurrency and Flyway integration | Earlier combined-run failure. Both assertions passed in isolation. Full regression remains open. |
| PS-QA-D04 | P1 | Linux React regression | Cross-run discrepancy between five clean-container failures and the successful Windows retry. Reproduce before assigning a cause. |
| PS-QA-D05 | P1 | Discovery, availability and booking contention | Measured release latency blocker. Repeat in a controlled runner after separately approved remediation. |
| PS-QA-D06 | P1 | Browser verification | Test runner and browser readiness blocker. No browser-product defect established from timeouts. |
| PS-QA-D07 | P1 | Spring test startup and payment verification | Default mail health contributor error. Test-only override passed existing logic assertions. |
| PS-QA-D01, PS-QA-D02 | P2 | Developer tooling and coverage reporting | Missing repository capabilities. Scope and remediate separately. |
| QA-010-D01 | P3 | Frontend initial bundle | Reproduced build warning. Client startup impact remains unmeasured. |
| QA-R02, QA-R03 | P1 pending scope review | Deployment security and product launch scope | Require production-equivalent configuration evidence or stakeholder disposition. |

QA-R01 is historical context for PS-QA-D05. The two identifiers refer to the same open latency concern.

**PS-QA-D06 integrated browser reproduction** The corrected Playwright harness reached a real Chrome page and failed the customer sign-in visibility assertion after 30 seconds. This is a red integrated gate. Inspect redacted authentication request and response timing and session initialization on the disposable fixture before assigning a product cause. The earlier headless-smoke timeouts remain separate runner evidence.

**PS-QA-D04 retest** The clean lockfile-based Linux run exited 0 and all 40 frontend cases passed. The five earlier failures did not reproduce. The prior failure remains recorded as evidence of runner sensitivity. No frontend business logic was changed for this retest.

### Remediation retest disposition

- PS-QA-D05 remains open. The separate benchmark missed both p95 gates, even though it completed with zero HTTP errors.
- PS-QA-D06 remains open. Chrome returned HTTP 200 for login before the authenticated profile request aborted. The run reached the aggregate harness deadline.
- PS-QA-D07 passed verification. The full backend run started the default payment fixture and passed all 33 cases without a global mail-health override.
- PS-QA-D08 is open at priority P1 as a regression blocker. The normalized-email rate-limit integration case returned HTTP 200 where it expected 429. A real-time fixed-window rollover can invalidate the test sequence. The test now fixes the application clock for the sequence. Product causality is unconfirmed.

### Follow-up disposition

- PS-QA-D05 remains open for 5 km search. The first follow-up benchmark aborted during warm-up. The standalone retest passed 24-court availability at 276.8 ms p95 and missed the search gate at 4,882.3 ms p95.
- PS-QA-D08 remains open. The fixed-clock regression reached repeated registration and timed out waiting for HTTP. The current failure provides no verification of the complete rate-limit sequence.
- PS-QA-D09 is open at priority P1 for verification. The full regression could not complete booking concurrency container startup, database restart recovery or email verification. All five concurrency cases passed on the focused rerun. Restart recovery and email verification remain open.

**PS-QA-D08 passed on retest.** The revised fixed-clock login and registration cases passed in the 88-case Flyway suite. The rate policy and password hashing remain unchanged.

**PS-QA-D05 passed the local retest.** Measured p95 was 341.4 ms for 5 km search and 104.3 ms for 24-court availability. Prior high variability warrants confirmation in release conditions.

**PS-QA-D06 approval refresh verified.** Chrome reached the owner workspace and weekly-hours setup through live role reload. Its later axe failure was reported separately.

**PS-QA-D10** is the weekly-hours accessibility finding. Axe reported low contrast on weekday options during menu closure. The rerun waits for the menu to close before checking the form. The closed-form accessibility checkpoint passed on the final Chrome run.

**PS-QA-D11 · High · Regression passed.** A backward application clock could stamp a spent recovery challenge before its issue time and violate the PostgreSQL check constraint. The timestamp now preserves the challenge invariant. Both concurrent password-reset variants passed on real PostgreSQL. The specific constraint behind the original two HTTP 500 responses was unavailable in the logs.

**PS-QA-D12 · Medium · Regression passed.** The owner reservation authorization fixture assigned a revocation timestamp earlier than the membership's creation time after the database wall clock moved backwards. PostgreSQL rejected the update and the revocation assertions could not run. The fixture now uses the later of the database time and the previous update timestamp. The authorization case passed in the final full backend run.
