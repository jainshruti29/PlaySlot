# Defect register

No new behavior defects were confirmed during QA-000. Historical findings below require independent reproduction.

| Candidate | Severity | Impact | Current evidence and closure criteria |
| --- | --- | --- | --- |
| QA-R01 | High | Discovery and availability may exceed release latency | Historical p95 misses. Reproduce on agreed fixture and record repeatable passing tails. [PS-100 evidence](../TEST-EXECUTION-PS-100.md) |
| QA-R02 | High | Public authentication protection depends on deployment controls | Repository budget exists. Validate ingress limits, trusted client address and administrator authentication. [Security review](../SECURITY-REVIEW.md) |
| QA-R03 | High | Required launch capabilities or proof of recovery may be incomplete | Determine walk-in, settlement, supported client and restore disposition against the master plan. [Launch gaps](../MASTER-TEST-PLAN.md#untested-business-risks-and-acceptance-scenarios) |

For confirmed defects record ID, revision, environment, case, reproducible steps, expected/actual, evidence, severity, business impact, recommended remediation and retest status. Critical means compromised security, money, data integrity or an unusable core operation. High means a major release requirement fails or lacks a viable workaround. Medium means material degradation with a workaround. Low means limited impact.
