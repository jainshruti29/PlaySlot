# PlaySlot feature guide

PlaySlot is a sports venue marketplace. Customers discover venues and reserve courts, partners configure venues and manage inventory, and administrators handle approvals and operational exceptions. This guide covers the web application, its supporting APIs, and the conditions needed to exercise each workflow.

## Start a manual test

Open the [local web app](http://127.0.0.1:5173/) and check [backend health](http://127.0.0.1:8082/actuator/health). The development stack uses PostgreSQL with PostGIS, Redis, and Mailpit. Use synthetic accounts and sandbox payment credentials. [Local setup](../README.md#quick-start)

| Journey | Starting point | What you need |
| --- | --- | --- |
| Create an account and verify email | [Create account](http://127.0.0.1:5173/register) | A test email address and the latest verification message for it in [Mailpit](http://127.0.0.1:8025/). |
| Find and book a court | [Discover](http://127.0.0.1:5173/) | A published venue near the chosen location, an active court, and future inventory with a price. Sign in to reserve. |
| Manage a venue | [Venues](http://127.0.0.1:5173/venues) | An approved owner and a venue that the owner can manage. Complete venue review before publication. |
| Review operations | [Administration](http://127.0.0.1:5173/admin) | An account with administrator privileges. Public registration creates customer accounts. |

The latest local startup check confirmed the web routes, proxied backend health, and Mailpit connectivity. A 5 km Bengaluru search returned an empty result with the local data at that time. Search availability depends on the data in your local database. Razorpay was disabled for that startup.

## Accounts, sessions, and authorization

| Feature | Behavior and how to exercise it |
| --- | --- |
| Registration and sign-in | Register a customer account with validated inputs. Passwords are stored as hashes. Sign in with the account and open [Account](http://127.0.0.1:5173/account). Registration responses exclude password and token-storage internals. |
| Email verification and password reset | Use [Verify email](http://127.0.0.1:5173/verify-email) or [Reset password](http://127.0.0.1:5173/recover). Request a code, find the matching message in Mailpit, and submit it. Challenges expire and can be consumed once. Recovery requests are rate limited and use responses that avoid revealing whether an email address is registered. |
| Profile and password management | View and update supported account details and change the password. The API protects fields such as role and account status. Password reset invalidates existing sessions. |
| Session lifecycle | Short-lived signed access tokens and rotating refresh sessions support sign-in persistence. Refresh replay, expired sessions, and revoked sessions are rejected. Logout revokes the refresh session. Browser session requests use the authentication design's CSRF controls. |
| Access control | Customer, owner, and administrator permissions apply on the server. Access to a booking or partner venue also depends on customer ownership or active venue membership. Try switching between two separate test accounts to confirm that private records stay scoped to the signed-in account. |

[Identity design and authentication contracts](architecture/lld/identity.md)

## Customer discovery and booking

| Feature | Behavior and how to exercise it |
| --- | --- |
| Location and sport selection | Choose a city manually or use browser geolocation. Deny browser location permission and try the manual selector. Sport categories come from the database-backed catalog. |
| Nearby search | Search uses PostGIS geography and distance calculations, bounded radius, and published venues. The current public endpoint accepts latitude, longitude, radius, and an optional sport. Court type, amenities, indicative-price filtering, alternate sorting, and cursor pagination exist in the internal query layer. The public endpoint returns the first page with a `hasMore` indicator. |
| Map and venue details | Select a venue card or map marker and open the venue details. The details surface its photos, sports, amenities, courts, and indicative pricing when supplied. Loading and empty states handle missing or pending results. |
| Slot selection | Choose a date and court, then select sessions from the venue details grid. The grid shows session time, price, and availability. Availability uses venue-local dates and excludes unsuitable inventory for customer selection. The checkout flow refreshes availability before reserving. |
| Quote and reservation | Checkout displays a price breakdown and uses server-calculated totals in integer paise. A multi-slot reservation is atomic. PostgreSQL locking protects shared court inventory across concurrent requests. An idempotency key supports safe retries of the same request. |
| Hold and checkout | A pending booking holds the selected slots for a configurable duration, defaulting to five minutes. The checkout countdown uses the server's expiry timestamp. Conflicts are surfaced if a slot becomes unavailable. Expired holds release inventory through a scheduled job. |
| Booking history and cancellation | Open [Bookings](http://127.0.0.1:5173/bookings) for your reservations and their statuses. Where policy permits, cancel an eligible booking and check its updated status. Cancellation records history, releases inventory, and records refund work when applicable. |

[Discovery](architecture/lld/search.md) · [Slot inventory](architecture/lld/slot-inventory.md) · [Booking state and cancellation](architecture/lld/booking-engine.md)

## Owner onboarding and venue operations

| Feature | Behavior and how to exercise it |
| --- | --- |
| Owner onboarding and venue approval | Submit onboarding information and follow the approval state. Administrator approval grants the appropriate access. Owners cannot approve themselves. After gaining owner access, configure a venue, submit it for review, and publish it once approved. |
| Venue details and lifecycle | Manage venue information, address, coordinates, sports, and amenities. Ownership checks apply to changes. Deactivation preserves references used by historical bookings. |
| Courts and turfs | Configure multiple bookable resources with sport, surface, capacity, indoor/outdoor attributes, and operational status. A physical court's inventory stays shared when multiple sports are offered. |
| Photos | Upload supported image files through the Photos panel. The backend checks authorization, format and file size. Development uses local storage and a production adapter supports object storage. Public photo access follows venue visibility. |
| Hours and closures | Set the venue timezone, add weekly hours, and configure date-specific exceptions and maintenance closures. Schedules support overnight intervals and validate overlaps. Court-level overrides are available through the API. |
| Slot generation and pricing | Generate fixed-duration slots from schedules and closures. Generation is idempotent and preserves existing reservations. Base and time-based rules calculate exact prices with deterministic precedence. The automatic generation job is configurable and disabled by default. |
| Dashboard and calendar | Open the venue's Overview or Calendar tab for upcoming reservations, occupancy, gross booking value, and court activity. Daily and weekly calendar views show available, held, booked, and blocked inventory. Authorized manual blocking and reopening protect existing reservations and record changes. Owner reservation APIs are scoped to the venue. |

Use the venue's Calendar tab for owner inventory. The standalone `/availability` route is a shell section. Customer availability is part of venue details. [Venue lifecycle and operations](architecture/lld/venue.md) · [Inventory and pricing rules](architecture/lld/slot-inventory.md)

## Payments, refunds, and receipts

| Feature | Implemented behavior |
| --- | --- |
| Razorpay checkout | The backend creates sandbox orders from the stored booking total. The web checkout handles success, dismissal, failure, and pending states. The browser callback does not establish confirmation. The sandbox adapter needs configured test credentials. Automated tests can use a fake provider. |
| Verified payment and booking confirmation | The webhook adapter verifies the signature against the raw request body and deduplicates provider events. The backend checks the expected amount and inventory state before confirming. Late capture or mismatched provider state can require a refund or reconciliation instead of confirmation. |
| Refund processing | The refund workflow records pending, completed, and failed outcomes, supports full and partial policy outcomes, and uses an idempotent provider request identity. Provider work can be retried and reconciled. |
| Reconciliation and payment history | Scheduled checks compare unresolved attempts and refunds with provider state. Operations can inspect reconciliation alerts. Authorized customer and administrator payment-history APIs expose transaction summaries. Confirmed bookings can expose receipt data derived from the verified amount. |

Payment order creation, provider-backed refunds, and live sandbox reconciliation require the applicable enable flags and sandbox settings. Receipt data carries no tax-invoice certification. [Payment workflow and configuration](architecture/lld/payment.md)

## Administration and operational APIs

| Feature | Entry point and behavior |
| --- | --- |
| Administrator dashboard | [Administration](http://127.0.0.1:5173/admin) shows user, venue, and booking totals, payment exceptions, and operational status. List views use pagination and access is audited. |
| Venue moderation | The administrator review panel supports approval, rejection, and suspension with reasons. Review history is retained and decision notifications are sent to affected owners. |
| Owner approval and sports catalog | Administrator APIs handle owner application decisions and catalog CRUD. The public list supplies active sports to discovery. Seed entries include cricket, football, badminton, tennis, basketball, and pickleball. |
| Support and disputes | Customers can open support cases linked to their own bookings or payment issues, add comments, and read case history through `/api/v1/me/support-cases`. Administrators use `/api/v1/admin/support-cases` to review, comment, and change statuses. Changes are audited. |
| Activity reports and CSV | Owner and administrator report APIs provide date-filtered booking activity, occupancy, gross booking value, and refunds. CSV exports escape formula-like values. Owner reports are limited to the venue scope. |
| Notifications and outbox | Booking, payment, and cancellation events are recorded transactionally in the outbox. A worker polls and delivers independently of the booking transaction, with bounded retries, backoff, deduplication, and failure visibility. Email templates cover registration or verification and booking, cancellation, and refunds. An optional SMS adapter requires configuration. |

[OpenAPI contract](architecture/lld/openapi.yaml)

## Engineering and quality controls

- The Java 21 and Spring Boot backend is a modular monolith. Feature modules separate API, application, domain, and infrastructure concerns. Architecture tests enforce dependency boundaries.
- PostgreSQL owns inventory consistency. Flyway applies migrations, and Hibernate validates the schema. Availability has an optional Redis read cache. Booking writes check PostgreSQL regardless of cached data. Search includes geography indexes and measured query-plan work.
- REST APIs use validation, standardized problem responses, correlation IDs, and explicit pagination conventions. Times are recorded in UTC and presented according to the venue's timezone where applicable.
- The React and TypeScript frontend uses Vite, Material UI, and TanStack Query with a typed HTTP client, cancellation, and centralized handling of errors. Keyboard navigation, focus behavior, and responsive journeys have dedicated test evidence.
- GitHub Actions defines backend, migration, frontend, lint, contract, and dependency checks. Compose provides the local infrastructure. [Architecture](architecture/README.md) · [Database ERD](architecture/database-erd.md) · [CI workflow](../.github/workflows/ci.yml)

## Current test evidence and scope

- The final backend regression passed 182 executed tests with zero failures or errors. The browser and load harnesses were opt-in skips in that run. Prior separate Chrome verification passed three scenarios. The last recorded eight-client performance retest reported 341.4 ms p95 for 5 km search and 104.3 ms p95 for 24-court availability. These are local measurements. [Execution report](qa/TEST_EXECUTION_REPORT.md) · [Performance evidence](qa/PERFORMANCE_TEST_REPORT.md)
- Native mobile apps, customer reviews and ratings, owner payout or settlement management, and walk-in creation remain scope gaps in the checked repository. The web app supports responsive layouts, administrator venue review, and provider payment/refund reconciliation. [Product baseline](PROJECT-CONTEXT.md) · [QA campaign](qa/PS-QA-CAMPAIGN.md)
- Stakeholder UAT, production-scale recovery evidence, and release authorization remain open. [Release readiness](qa/RELEASE_READINESS_REPORT.md)
