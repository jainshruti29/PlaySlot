# Test case catalog

All cases are planned. Use isolated synthetic fixtures with separate customer, owner and administrator identities.

| ID | Scenario and expected outcome |
| --- | --- |
| DB-01 | Apply migrations to empty and populated disposable databases. Verify constraints, upgrade and restore preserve committed data. |
| ID-01 | Register with normalized email, sign in, reject invalid or disabled accounts, exercise the rate-limit boundary and recovery. |
| ID-02 | Verify and reset through Mailpit. Expired or reused codes and revoked refresh sessions fail with safe responses. |
| VN-01 | Onboard, review, publish and suspend a venue. Reject self-approval and cross-owner reads and writes. |
| VN-02 | Exercise court, schedule and image management. Reject invalid coordinates, media and overlapping hours. |
| DS-01 | Check near/far, radius boundary, filters, equal-distance cursor ties, unpublished venues and denied location permission. |
| AV-01 | Check closures, overnight and DST boundaries, effective rates, expired holds and multi-court reads after cache outage. |
| BK-01 | Hold multiple slots atomically, reject conflicts and changed idempotency payloads, verify expiry and cancellation release. |
| BK-02 | Race online holds, walk-ins and maintenance on one physical court. Verify at most one overlapping active claim. |
| PY-01 | Reject invalid webhook signatures, amount mismatch and replay. Verify late captures cannot confirm unavailable inventory. |
| PY-02 | Verify full and partial refunds, provider timeout, retry and reconciliation against persisted amounts. |
| PY-03 | Match payouts, commissions, reversals and repeated imports to synthetic provider statements. |
| OP-01 | Exercise notification retry, lease recovery, database and application restart. Verify booking durability. |
| OP-02 | Check report time boundaries, owner isolation, CSV safety, and scoped support-case history. |
| RV-01 | Permit one eligible completed-booking review and verify concurrent duplicate handling and rating aggregates. |
| UX-01 | Run customer, partner and admin journeys on the supported browser and device matrix. Check keyboard, focus, announcements and contrast. |
| PF-01 | Measure both p95 blockers and booking contention with fixed data, request counts and routing. Verify every unexpected response and DB overlap count. |

For each execution add prerequisites, fixture identifiers, exact commands, expected versus observed outcome, defects and evidence to the [execution report](TEST_EXECUTION_REPORT.md).
