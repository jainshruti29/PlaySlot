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
