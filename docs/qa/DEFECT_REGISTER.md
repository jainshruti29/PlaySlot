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
