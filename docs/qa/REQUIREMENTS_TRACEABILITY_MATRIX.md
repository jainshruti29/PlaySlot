# Requirements traceability matrix

QA-010 executed backend, API contract and migration checks. The table maps planned case IDs. Individual case acceptance remains pending until the associated evidence is recorded. Requirement IDs follow the project master plan. [Baseline traceability](../MASTER-TEST-PLAN.md)

| Requirements | Planned cases | Evidence to collect |
| --- | --- | --- |
| MVP-01–02 Identity and recovery | ID-01, ID-02 | HTTP, session and Mailpit evidence |
| MVP-03–04 Partner approval and venue setup | VN-01, VN-02 | Browser, audit rows and private media authorization |
| MVP-05–06 Discovery, availability and pricing | DS-01, AV-01 | PostGIS queries, UTC and venue-local boundary fixtures, pricing revisions |
| MVP-07–09 Booking, payment and refunds | BK-01, BK-02, PY-01, PY-02 | Real database claims, fake provider state, sandbox evidence if approved |
| MVP-10 Notifications | OP-01 | Outbox persistence, worker recovery and Mailpit receipt |
| MVP-11–12 Reports and support | OP-02 | Source reconciliation, CSV and scoped case access |
| MVP-13 Walk-ins | BK-02 | Verify an actual partner entry point and overlap behavior |
| MVP-14 Reviews | RV-01 | Verify supported entry point, eligibility, uniqueness and ratings |
| MVP-15 Payout reconciliation | PY-03 | Statement reconciliation, exact paise and replay evidence |
| MVP-16 Deployment and recovery | DB-01, OP-01, PF-01 | Clean and populated migrations, restore and capacity evidence |
| MVP-17 Clients and accessibility | UX-01 | Confirm web and native Android scope, keyboard and assistive technology evidence |

Walk-ins, native Android, review behavior and settlements require source and product-scope confirmation before execution. Absence from checked routes or a test inventory is an investigation lead.

QA-010 supplies partial DB-01 evidence for empty-schema migration and a populated V37-to-V38 catalog upgrade. Backup restore, rollback and upgrade coverage for representative booking and payment data remain NOT EXECUTED. [QA-010 evidence](TEST_EXECUTION_REPORT.md#qa-010-build-migration-and-api-contract-checks)

## PS-QA-001 implementation task index

Application baseline 9d86215. The index matches each of the 100 implementation IDs against Git subjects and baseline paths by exact task ID. Links point to surviving repository artifacts. A history or filename match identifies a review starting point. Functional acceptance requires the case evidence above. A blank entry requires source-based reconciliation.

| Implementation task | Up to three matching commits | Up to three matching repository paths |
| --- | --- | --- |
| PS-001 | — | — |
| PS-002 | — | — |
| PS-003 | — | — |
| PS-004 | — | — |
| PS-005 | 77681b5, 21faca6 | — |
| PS-006 | — | — |
| PS-007 | — | — |
| PS-008 | — | — |
| PS-009 | — | — |
| PS-010 | — | — |
| PS-011 | — | — |
| PS-012 | — | — |
| PS-013 | — | — |
| PS-014 | — | — |
| PS-015 | — | — |
| PS-016 | — | — |
| PS-017 | — | — |
| PS-018 | — | — |
| PS-019 | — | — |
| PS-020 | — | — |
| PS-021 | — | — |
| PS-022 | 85b661e | — |
| PS-023 | d7d765f | — |
| PS-024 | b9c0b7c | — |
| PS-025 | 7e42340 | — |
| PS-026 | d09dfb9 | — |
| PS-027 | 5f00289 | — |
| PS-028 | 12bd173 | — |
| PS-029 | 75f4ab8 | — |
| PS-030 | 2eae7b0 | — |
| PS-031 | ecae36d | — |
| PS-032 | fdaa72a | — |
| PS-033 | a852200 | — |
| PS-034 | e2b565a | — |
| PS-035 | 65279c8 | — |
| PS-036 | 62fe9f4 | — |
| PS-037 | 3572b6f | — |
| PS-038 | 8e33937 | — |
| PS-039 | 188e8a7 | — |
| PS-040 | 955519d | — |
| PS-041 | 9b77ff0 | — |
| PS-042 | — | — |
| PS-043 | 0b24f04 | — |
| PS-044 | 8ac9e39 | — |
| PS-045 | b9ca496 | — |
| PS-046 | 713dd3f | — |
| PS-047 | 3698929 | — |
| PS-048 | 15259b4 | — |
| PS-049 | 01cee09 | — |
| PS-050 | b7c8e1d | — |
| PS-051 | c306012, a3aba7b | — |
| PS-052 | a585863 | — |
| PS-053 | 52f0b8f | — |
| PS-054 | 019c5ca | — |
| PS-055 | efedb62 | — |
| PS-056 | 937d9c1 | — |
| PS-057 | 0ac8d69 | — |
| PS-058 | bf08e10 | — |
| PS-059 | 19bfa66 | — |
| PS-060 | 35849e2 | — |
| PS-061 | a270202, 5ce50fa | — |
| PS-062 | f796186 | — |
| PS-063 | 4472d82 | — |
| PS-064 | 02921b5 | — |
| PS-065 | 761af1b | — |
| PS-066 | 299fe96 | — |
| PS-067 | 737fbfa | — |
| PS-068 | a102179 | — |
| PS-069 | 39250f9 | — |
| PS-070 | 3d72fdf | — |
| PS-071 | 5bb57fd | — |
| PS-072 | 96d8088 | — |
| PS-073 | fc163ef | — |
| PS-074 | 6d93fb5 | — |
| PS-075 | 8e580be | — |
| PS-076 | deba84d | — |
| PS-077 | 5308891 | — |
| PS-078 | 1c984e3 | — |
| PS-079 | e2e0197 | — |
| PS-080 | 32547ef | — |
| PS-081 | 8a8de6e | — |
| PS-082 | 797b909 | — |
| PS-083 | e65274d | — |
| PS-084 | 9da768a | — |
| PS-085 | 0ec0459 | — |
| PS-086 | 609cb6c | — |
| PS-087 | 7408213 | — |
| PS-088 | dcffc30 | — |
| PS-089 | 128fc3e | — |
| PS-090 | be6cdc6 | — |
| PS-091 | 029ebe4 | — |
| PS-092 | 5505fc0 | — |
| PS-093 | 586b333 | — |
| PS-094 | — | — |
| PS-095 | — | — |
| PS-096 | 5817743 | — |
| PS-097 | 0e4b1b3 | — |
| PS-098 | 0e1ceaa | — |
| PS-099 | b0b9107 | — |
| PS-100 | 9d86215, 6478298, d0d88fa | [TEST-EXECUTION-PS-100.md](../../docs/TEST-EXECUTION-PS-100.md) |
