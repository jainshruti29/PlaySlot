# Independent QA master test plan

**Task QA-000** · Planning and environment preflight. Baseline `9d86215` from approved `main`. Execution occurs on `qa/production-validation`.

Validate the customer, venue partner and administrator journeys against the stated requirements and independently inspect each contract. Prior implementation and test reports are leads for verification. [Product baseline](../PROJECT-CONTEXT.md) · [Existing release criteria](../MASTER-TEST-PLAN.md)

## Execution order and exit criteria

| Task | Scope | Required evidence |
| --- | --- | --- |
| QA-010 | Isolated environment, builds, migrations, contracts | Reproducible fixture startup, clean and populated upgrade, migration constraints, checked OpenAPI and passing builds |
| QA-020 | Customer, partner and admin behavior | Positive, negative, boundary and failure cases with browser, HTTP and persisted-state evidence |
| QA-030 | Concurrency, payment, notifications and recovery | Real PostGIS race checks, fake or sandbox payment reconciliation and outage/restart evidence |
| QA-040 | Access control and release security | Defensive review, authorized regression checks, redacted evidence and verified remediation |
| QA-050 | Capacity and responsiveness | Approved workloads, client and server p95, request counts, errors and no overlapping accepted claims |
| QA-060 | Accessibility, devices, UAT and decision | Confirmed client scope, representative stakeholder sign-off and a gate-by-gate verdict |

A release requires current evidence for every critical requirement, disposition of high-priority risks, zero unresolved release-blocking defects and a recorded approval. Use 500 ms search, 300 ms availability and 500 ms hold p95 targets for the agreed workloads. Keep production and provider systems outside the local execution boundary. A production-like staging run needs an approved environment and workload.

Before any expensive suite, major installation, or system configuration change, pause for approval. Record each case as PASSED, FAILED, BLOCKED or NOT EXECUTED. Keep defect reports separate. Leave existing assertions and business logic in place during independent validation. [Environment](TEST_ENVIRONMENT.md) · [Evidence schema](TEST_EXECUTION_REPORT.md)
