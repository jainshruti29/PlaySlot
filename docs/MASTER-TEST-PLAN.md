# PS-091 — MVP master test plan

## Scope and release decision

Requirements come from the [project baseline](PROJECT-CONTEXT.md), [architecture and quality targets](architecture/README.md), [module contracts](architecture/lld/README.md), and [REST contract](architecture/lld/openapi.yaml). The [court inventory decision](architecture/adr/0002-postgresql-court-inventory.md) and [payment reconciliation decision](architecture/adr/0003-payment-reconciliation-and-outbox.md) govern the main correctness gates. Requirement IDs below are stable traceability references. The React customer journey is present in this checkout. The native Android journey specified by the baseline remains open.

**Release gate** requires passing evidence for each C row and its stated gaps, or a recorded product decision changing launch scope. H rows also require a named disposition before release. A requirement can have substantial automated coverage and still have a release-blocking gap. PS-091 documents existing evidence and missing coverage. The wider MVP coverage criterion remains open.

## Evidence key

- **Unit/client** covers isolated domain rules, adapters with test doubles, and React component or client tests. React tests use mocked boundaries and do not exercise a deployed system.
- **Integration** covers real PostgreSQL persistence, transaction boundaries, Testcontainers, or local Mailpit. **API** covers HTTP behavior through a running Spring application.
- **E2E** requires a real browser or target device with the running frontend, backend, and dependencies. Payment sandbox and external storage require separate provider evidence.
- **Security** maps authorization and defensive regression checks to existing suites. These checks are part of those suites and do not imply a separate penetration test.
- **Performance** maps measured evidence. A concurrency correctness test does not establish a latency or throughput baseline.
- **C** indicates a critical launch requirement. **H** indicates a high-priority operational or experience requirement. A dash indicates no evidence claimed for that layer. **Gxx** points to concrete missing evidence below.

### Test sources

- **F** [FlywayMigrationIT](../backend/src/test/java/com/playslot/FlywayMigrationIT.java) covers migrations, identity, catalog, discovery, availability, pricing and booking.
- **B** [BookingConcurrencyIT](../backend/src/test/java/com/playslot/BookingConcurrencyIT.java) covers concurrent database claims, retries, expiry and resale.
- **P** [PaymentSchemaIT](../backend/src/test/java/com/playslot/PaymentSchemaIT.java) covers payment workflows, reports, operations, notifications and support.
- **U** [backend tests](../backend/src/test/java/com/playslot), **W** [React tests](../frontend/src) and **Q** [search database benchmark](architecture/lld/search-performance.md). **L** [PS-096 HTTP load baseline](architecture/lld/load-performance.md) covers search, availability, and booking.
- **CI** [GitHub Actions workflow](../.github/workflows/ci.yml) builds and runs the service suites and scans dependency inventories. Its configuration is evidence of intended execution. Consult the run for the release revision to determine its result.

## Requirements traceability matrix

| ID | Priority and expected behavior | Unit / client | Integration | API | E2E | Security | Performance | Open evidence |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| MVP-01 | C · Register one customer per normalized email, authenticate valid accounts and safely manage profiles | U CustomerRegistrationTest, W session | F uniqueness and concurrent registration | F registration, login, profile and password change | PS-092 register and sign in | F safe responses, protected fields, disabled accounts and live role grants | — | G01 |
| MVP-02 | C · Verify email and reset passwords with expiring single-use codes. Rotate refresh sessions and revoke on replay or logout | W session | F token constraints and Mailpit delivery | F verification, reset, expiry, concurrent refresh and logout | — | F invalid signatures and claims, replay, account enumeration and cross-origin restrictions | — | G01 |
| MVP-03 | C · Independently approve venue partners and venues. Audit approvals, rejection and suspension | W VenueReviewPanel | F onboarding, P approval audit and email queue | F onboarding and P review decisions and history | PS-093 owner application, venue approval and publication | F and P self-approval, stale versions and forbidden roles | — | G01 |
| MVP-04 | H · Administer sports and let venue owners maintain facilities, courts, amenities and photos | W venue forms | F venue geography and related mappings | F catalog CRUD, venue setup and local photo upload | PS-093 venue and court setup | F venue isolation, content type and upload size validation | — | G05 |
| MVP-05 | C · Discover visible venues by sport, radius, resource, price and amenities, with stable ordering and manual location fallback | U NearbyVenuesTest, MapboxLocationProviderTest. W DiscoveryPage | F geography, exact radius, visibility and combined filters | F anonymous discovery and paging | PS-092 city and sport search | F unpublished venue exclusion | Q single-client database timings | G01, G03 |
| MVP-06 | C · Generate fixed slots from venue-local schedules, closures and pricing. Availability excludes unusable slots and shows exact prices | U SlotGridTest, SlotGenerationJobTest and RedisSlotDayCacheTest. W SlotSelection | F non-overlap, overnight generation, pricing revisions and scheduler coordination | F pricing, availability and closure controls | PS-092 dated slot selection | F scoped writes and protected reservations | — | G01, G03 |
| MVP-07 | C · Reserve consecutive slots atomically, prevent conflicting claims across sports, expire holds and make retries idempotent | U BookingHoldExpiryJobTest. W SlotSelection and BookingPages | B atomicity, cross-sport race, concurrent retries and expiry. F claim constraints | F checkout, key scope, booking reads and cancellation authority | PS-092 quote and reserve | F ownership and stale-hold rejection | — | G01, G03, G06 |
| MVP-08 | C · Calculate orders on the server. Confirm only after verified capture. Handle duplicate, failed, late and inconsistent events | U RazorpayOrderProviderTest. W BookingPages | P capture, late success, expiry race and reconciliation | P signed webhooks and authorized receipts/history | PS-092 test checkout and verified capture | P raw signature checks, account binding, amount mismatch and replay | — | G01, G02, G03 |
| MVP-09 | C · Cancel under snapshotted terms, release claims exactly once, refund safely and reconcile pending money movements | W BookingPages exercises status and history | B cancellation vs resale. F single refund event. P partial/full refunds, retry and reconciliation | F cancellation policy and P authorized payment history | PS-092 paid booking cancellation | F customer and venue scope. P provider identity and refund constraints | — | G01, G02 |
| MVP-10 | C · Deliver durable registration, booking, cancellation, refund and venue-decision notifications with retry and terminal visibility | U HttpSmsNotificationChannelTest | P transactional outbox, retry/backoff, lease reclaim and Mailpit | P administrator failed-event visibility and F verification mail flow | — | P failure visibility limited to admin | — | G04 |
| MVP-11 | C · Scope calendars, dashboards and reports to allowed venues. Reconcile bookings, occupancy, gross value and refunds, including safe CSV | U ActivityReportCsvTest. W OwnerOverview, OwnerCalendarPanel and AdminDashboard | P source reconciliation and occupancy through closure changes | P owner/admin reports, CSV, dashboards and calendar | — | P foreign venues, role rejection and formula-injection protection | — | G01, G08 |
| MVP-12 | C · Track booking and payment support cases with customer ownership, administrator updates and history | — | P durable audit and comment idempotency | P create, list, detail, comment, status and audit history | — | P cross-account and role rejection, customer-safe timeline | — | G01 |
| MVP-13 | C · Record walk-ins against the same physical inventory as online holds and maintenance | — | F schema supports channel. B covers cross-sport online claims | — | — | — | — | G06 |
| MVP-14 | H · Allow one review per eligible completed booking and keep venue ratings accurate | — | — | — | — | — | — | G07 |
| MVP-15 | C · Reconcile owner payouts and commission against verified captures, refunds and provider settlements | — | P captures, refunds and payment reconciliation as upstream evidence | — | — | — | — | G09 |
| MVP-16 | C · Deploy without data loss, preserve module boundaries, recover committed work and meet approved performance and availability targets | U ModuleBoundariesTest, ApiConventionsTest and smoke test | F clean migration. P outbox rollback and retries | CI verifies build and migration suites | — | CI dependency scan configured | Q database-only search baseline | G03, G04, G10 |
| MVP-17 | C · Complete the required customer journeys on the supported client surfaces with accessible interactions | W discovery and slot selection components | — | F and P backend contracts used by clients | PS-092 customer web journey | W session behavior | — | G01, G11 |

## Untested business risks and acceptance scenarios

| Gap | Affected requirements and risk | Evidence required | Accountable area |
| --- | --- | --- | --- |
| G01 | MVP-01–09, MVP-11–12, MVP-17 · A passing API and passing mocked UI can still fail together | Run a real web browser against seeded services. Exercise registration with Mailpit, recovery and logout, manual discovery, hold/conflict/expiry, fake-provider payment and refund, and venue onboarding, reports and support by separate customer, owner and admin accounts. Verify persisted outcomes. | QA and web |
| G02 | MVP-08–09 · Provider contract or account configuration differs from local fakes | In Razorpay test mode, record real checkout, webhook delivery and verification, server-side capture, and partial refund reconciliation. Use permitted test credentials and redact evidence. | Payments |
| G03 | MVP-05–08, MVP-16 · Contention or cold cache causes timeouts or excessive lock waits | Use L as the local HTTP baseline. Repeat in staging with approved traffic and data volumes, cold and warm caches, and mixed workloads. Evaluate proposed p95 targets of 500/300/500 ms. The historical broad-radius SQL p95 exceeded 1.6 s on its larger local fixture. | Performance and backend |
| G04 | MVP-10, MVP-16 · A real provider outage or process loss leaves notifications delayed or undelivered | Restart a worker mid-delivery with another worker active. Verify reclaim, retries, observable terminal failures and recovery. Exercise actual email and optional SMS only when those adapters are in release scope. | Operations |
| G05 | MVP-04 · Production photo access or lifecycle behaves differently from local storage | Use an isolated object-storage environment for authorized upload/read/delete, invalid files, failed upload cleanup and cross-venue isolation. | Venue and platform |
| G06 | MVP-07, MVP-13 · Online and walk-in requests can collide on the same resource without an exercised walk-in entry point | Record a walk-in through the partner API, then race it with online holds and maintenance. Exactly one owner may retain an overlapping active claim. Verify retry, authorization and cancellation. | Booking |
| G07 | MVP-14 · Reviews can be forged or counted twice | Verify completed-booking eligibility, one review per booking under concurrent repeats, role restrictions, moderation and recalculated aggregates. | Product and reviews |
| G08 | MVP-11 · Boundary dates or aggregate scale can misstate occupancy or refunds | Reconcile fixtures covering venue-local date conversion, mixed time zones, and refunds at exact interval boundaries. Test the supported export size and rejection above it. | Reporting |
| G09 | MVP-15 · Settlement math or repeated imports can overpay a venue | Reconcile captures, partial refunds, fees, commission and payout batches to provider statements in exact paise. Verify replay, missing transfers, reversals and owner isolation. | Finance and payments |
| G10 | MVP-16 · An upgrade or restore can lose state or leave replicas incompatible | Use the [PS-097 local restart evidence](architecture/lld/booking-resilience.md). Run a populated-database upgrade and staged rollback or forward fix. Restore a backup in isolation, reconcile inventory and payments, replay pending events and record actual recovery time and loss against approved targets. Run synthetic availability checks under the approved SLO. | Platform |
| G11 | MVP-17 · Web keyboard, focus, semantics and automated WCAG checks have executable coverage. Native Android and manual assistive-technology checks remain open. | Confirm launch client scope and run the applicable device and assistive-technology matrix. See the [PS-098 web accessibility assessment](ACCESSIBILITY.md). | Product, mobile and accessibility |

## PS-092 customer browser scenario

The [Playwright customer journey](../frontend/e2e/customer.e2e.mjs) exercises the React app and real HTTP endpoints for registration, login, search, slot selection, booking, checkout, history and cancellation. It checks that the simulated browser success leaves the booking pending, then sends a signed test webhook and waits for the server to confirm the booking. The [Spring integration harness](../backend/src/test/java/com/playslot/CustomerJourneyIT.java) seeds a venue and a future slot in disposable PostGIS, replaces the payment provider in test scope, and verifies that cancellation releases the persisted court claim. This supplies customer browser evidence for G01. The remaining G01 journeys and real provider evidence stay open.

From `frontend/`, run `npm ci` and `npx playwright install chromium`. On CI Linux images that lack Chromium system libraries, run `npx playwright install --with-deps chromium`. From `backend/`, run:

```text
mvn -B -ntp -Pci-migrations "-Dit.test=CustomerJourneyIT" "-Dplayslot.e2e=true" clean verify
```

The test requires Java 21, Node, Docker, and loopback ports. It starts Vite and the backend on temporary ports. Set `PLAYSLOT_E2E_BROWSER_CHANNEL` to `msedge` or `chrome` to use an installed browser. Set `PLAYSLOT_E2E_FRONTEND` to the absolute frontend directory if building the backend from a copied workspace. On failure, Playwright saves traces and screenshots in the ignored `frontend/test-results/` directory.

## PS-093 owner and administrator browser scenario

The [owner and administrator journey](../frontend/e2e/owner.e2e.mjs) runs with the same Maven command as PS-092. It covers the owner application, venue and court setup, weekly hours, venue review and audit, publication, and blocking and reopening generated inventory. It checks the configured rate against public availability and verifies that a real customer hold appears in the owning venue's calendar and reservation API.

Playwright calls the application approval and pricing APIs directly because the portal has no screens for those operations. The venue approval itself uses the administrator dashboard. A separate owner with an active venue must receive 404 when reading the target venue's private data and reservations or trying to block its inventory.

## Execution and release evidence

The 18 December regression run records the authentication rate-limit fix, actual test outcomes, and the public-launch disposition. [PS-100 test execution report](TEST-EXECUTION-PS-100.md)

The [PS-099 browser and responsive matrix](BROWSER-TESTING.md) expands the same fixture-backed workflows to desktop and mobile viewport profiles on Chromium, Firefox and WebKit.

- On each change, run the backend from `backend/` with Java 21 and `mvn -B -ntp -Pci-migrations clean verify`. Follow CI for the disposable, empty `playslot_ci` database and Mailpit environment variables. The remaining integration suites provision their own PostgreSQL and Mailpit containers through Docker. Run `npm ci`, `npm run lint`, `npm run format:check`, `npm test` and `npm run build` from `frontend/` with a supported Node version.
- Before a release candidate, attach the CI run and results for G01–G11 or approved scope decisions. Record revision, environment and fixture, scenario IDs, expected and observed results, and evidence location. Keep provider credentials and customer data outside evidence.
- Keep the [engineering workflow](ENGINEERING-WORKFLOW.md) and architecture baselines authoritative. Update this matrix when a requirement, test, or release disposition changes.

### PS-091 verification on 2026-12-06

- Backend at `be6cdc6` passed Maven `clean verify` with the `ci-migrations` profile. All 49 Surefire tests and 123 Failsafe tests passed against the local fixtures, with zero skips. Flyway applied all 38 migrations.
- Frontend at the same revision passed type checking, production build, lint and formatting. Vitest passed 40 tests across 10 files with two workers and a 30-second test timeout.
- The release gaps remain open. This run exercised existing automated suites and did not generate browser/device, provider sandbox, load, or staging recovery evidence.
