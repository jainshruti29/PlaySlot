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
