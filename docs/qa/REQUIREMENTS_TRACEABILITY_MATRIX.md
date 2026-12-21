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
