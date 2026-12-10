# PS-014 — PlaySlot low-level design

**Status** Draft for implementation review.

This design covers Identity, Venues, Search, Slots, Bookings, Payments, and Notifications inside the Java 21 Spring Boot modular monolith. The [architecture guide](../README.md) and its ADRs govern the design. The [OpenAPI contract](openapi.yaml) describes the implemented versioned HTTP routes. The diagrams also cover planned work, including walk-in writes and customer notification history. Pricing and Venue Partnerships appear as supporting ports. Settlement and Reviews are outside this design.

Run `mvn -Dtest=OpenApiContractTest,ApiConventionsTest test` from `backend/` to check the OpenAPI routes and references, selected response record fields, cursor bounds, and representative HTTP responses. The route check includes conditionally enabled Razorpay controllers. Database-backed behavior is exercised by the integration suites.

## Shared implementation contracts

- HTTP adapters resolve a caller and validate inputs. Application services enforce actor role and resource scope before reading or changing owned data. Public discovery exposes published venues only. A UUID is an identifier and grants no access.
- Each module owns its PostgreSQL writes. Synchronous ports return immutable IDs, views, or decisions. Internal events are versioned and carry stable event IDs, aggregate IDs, and occurrence times. Persist an event with its source mutation. Each consuming transaction records the event ID alongside its effects.
- Persist instants in UTC and use half-open intervals. Resolve schedules using the venue's IANA time zone. Return a UTC instant and venue zone for presentation. Store prices and refunds as integer INR paise. Keep provider DTOs, HTTP DTOs, and persistence mappings in adapters.
- The OpenAPI draft uses bearer access tokens for private endpoints. The Razorpay webhook uses a signed raw payload. Errors use `application/problem+json` with a stable `code`. When validation identifies fields, the response includes `violations` with field and rule names. For protected resources, use `404` for absent or out-of-scope IDs and `403` for a caller lacking the required role. Validation and rule conflicts use the codes in the contract.
- For endpoints with `Idempotency-Key`, use a unique record scoped by principal, operation, and key. Include path IDs and normalized request data in the request fingerprint. Return the original success body and status for a committed identical request. Return `409 IDEMPOTENCY_MISMATCH` for changed inputs or `409 REQUEST_IN_PROGRESS` when an identical write is still processing. The record and native write commit together. Authentication and current authorization still apply on replay. Key retention requires an explicit policy.
- Pure reads keep transactions short. Provider requests occur outside database transactions. Workers claim work with a bounded lease and use a claim token when finalizing. Model bounded retries, failure visibility, and controlled replay. Logs carry trace and operation IDs and omit credentials, tokens, raw webhook contents, contact details, and rendered messages.

### Implemented HTTP conventions

Use `@Valid` on request bodies and bind paged query parameters to `CursorPageRequest`. The default `limit` is 20, and accepted values range from 1 to 100. `CursorPage` returns `items`, a nullable `nextCursor`, and an `asOf` instant. Each use case defines its own ordering, cursor encoding, and cursor validation.

Requests can supply a UUID in `X-Correlation-ID`. The response includes the accepted or generated ID, and API problems expose the same value as `traceId`. Validation responses omit rejected values. Map known use-case failures to `ApiProblemException` at the HTTP adapter, using a stable code and public detail. Unexpected errors use a generic public message.

Use Java `Instant` for machine timestamps and the injectable UTC `Clock` for current time. Serialize responses in ISO 8601 UTC with `Z`. Keep venue time zones separate for presentation and local calendar calculations. PostgreSQL connections use UTC sessions.

## Identity

See the [PS-023 identity design](identity.md) for the proposed entity model, RBAC matrix, and token lifecycle. It proposes checking account, session, and grants on private requests for revocation enforcement.

### Components

```mermaid
flowchart LR
  http["Auth and profile HTTP adapter"] --> auth["Identity application service"]
  auth --> cred["Password verifier port"]
  auth --> tokens["Token issuer port"]
  auth --> store["Account and session repository port"]
  store --> pg[("Identity-owned PostgreSQL tables")]
  security["Spring Security adapter"] --> tokens
```

### Classes

```mermaid
classDiagram
  class Account {
    +UUID accountId
    +AccountStatus status
    +Set platformRoles
  }
  class RefreshSession {
    +UUID sessionId
    +UUID familyId
    +Instant expiresAt
    +SessionState state
    +rotate()
    +revokeFamily()
  }
  class IdentityService {
    +login(credentials)
    +refresh(refreshToken)
    +logout(refreshToken)
    +resolvePrincipal(accessToken)
  }
  class TokenIssuer {
    <<interface>>
    +issueAccessToken(account)
  }
  IdentityService --> Account
  IdentityService --> RefreshSession
  IdentityService --> TokenIssuer
  Account "1" --> "*" RefreshSession
```

### Sequence

```mermaid
sequenceDiagram
  actor Client
  participant API as Identity HTTP
  participant Auth as Identity service
  participant DB as Identity PostgreSQL
  Client->>API: POST /auth/refresh
  API->>Auth: Rotate opaque refresh token
  Auth->>DB: Begin and lock session family
  alt Valid active token
    Auth->>DB: Consume token, store successor hash, commit
    Auth-->>Client: 200 access and refresh tokens
  else Reuse of a consumed token
    Auth->>DB: Revoke token family and commit
    Auth-->>Client: 401 INVALID_CREDENTIALS
  else Unknown, expired, or revoked token
    Auth->>DB: Complete without issuing credentials
    Auth-->>Client: 401 INVALID_CREDENTIALS
  end
```

Identity owns accounts, password hashes, platform roles, and hashed opaque refresh tokens. The Spring Security adapter validates short-lived signed access tokens; venue membership remains in Venue Partnerships and is checked when handling the relevant request. Login verifies a password hash, checks account status, and records a refresh session before returning tokens. Logout revokes the supplied refresh family and returns `204` even when the token is unknown. Existing access tokens retain their short lifetime unless privileged revocation requirements demand an additional check. A lost refresh response followed by reuse can revoke the family and require sign-in. Apply rate limits for login and refresh and use the same response for invalid credentials and disabled accounts. Provider or signing failures return a retryable service error without leaking token material.

## Venues

The [venue module design](venue.md) specifies structured addresses, media and amenities, approval and publication, and separate public, partner, and administration contracts.

### Components

```mermaid
flowchart LR
  http["Venue and court HTTP adapter"] --> catalog["Venue Catalog service"]
  catalog --> partner["Venue Partnerships membership port"]
  catalog --> court["Booking inventory guard port"]
  catalog --> persistence["Catalog repository and outbox ports"]
  persistence --> pg[("Catalog PostgreSQL tables")]
```

### Classes

```mermaid
classDiagram
  class Venue {
    +UUID venueId
    +ZoneId timeZone
    +PublicationState publicationState
    +long version
  }
  class Court {
    +UUID courtId
    +Set sportIds
    +CourtStatus status
    +long version
    +retire()
  }
  class OperatingHours {
    +DayOfWeek weekday
    +LocalTime opensAt
    +LocalTime closesAt
  }
  class InventoryGuard {
    <<interface>>
    +registerCourt(courtId)
    +closeIfNoFutureClaims(courtId)
  }
  class VenueCatalogService {
    +createCourt(command)
    +retireCourt(command)
  }
  Venue "1" *-- "*" Court
  Venue "1" *-- "*" OperatingHours
  VenueCatalogService --> Court
  VenueCatalogService --> InventoryGuard
```

### Sequence

```mermaid
sequenceDiagram
  actor Partner
  participant Catalog as Venue Catalog
  participant Scope as Venue Partnerships
  participant Booking as Booking inventory guard
  participant DB as PostgreSQL
  Partner->>Catalog: PATCH court with version and retirement
  Catalog->>Scope: Check venue membership and role
  Catalog->>DB: Begin transaction
  Catalog->>Booking: Lock court gate and check future claims
  alt Court version matches and no future claims
    Booking->>DB: Close Booking-owned gate
    Catalog->>DB: Retire catalog court and record event, commit
    Catalog-->>Partner: 200 retired court
  else Stale version or future claim
    Catalog->>DB: Roll back
    Catalog-->>Partner: 409 VERSION_CONFLICT or COURT_HAS_CLAIMS
  end
```

Venue Catalog owns address and coordinates, venue time zone, publication state, hours, and physical courts. The partner approval query gates venue creation. Catalog creation and the creator's membership grant through Partnerships share one transaction so a new venue retains an authorized manager. Newly created venues start as `DRAFT`. Operating-hours mutations remain outside the venue lifecycle design. Court creation registers a Booking-owned inventory gate in the same transaction before exposing the court. Catalog and Booking lock the court gate before either modifies inventory eligibility. Retirement rejects future or in-progress active claims and the operation commits across the two owners. Name and supported sports edits use optimistic versions. A sport change that invalidates an eligible session or future claim requires a guarded policy before implementation. Out-of-scope IDs are hidden.

## Search

The [nearby discovery design](search.md) defines the current proposed API contract and separates live Catalog visibility checks from Search-owned indicative offers.

### Components

```mermaid
flowchart LR
  http["Nearby search HTTP adapter"] --> search["Discovery query service"]
  search --> index["PostGIS query port"]
  search --> cache["Redis cache port"]
  search --> catalog["Venue Catalog visibility port"]
  events["Catalog and availability events"] --> projector["Discovery projection handler"]
  projector --> index
  index --> pg[("PostGIS Catalog read and Search offer projection")]
  cache --> redis[("Redis")]
```

### Classes

```mermaid
classDiagram
  class NearbyQuery {
    +GeoPoint origin
    +int radiusMeters
    +UUID sportId
    +String cursor
  }
  class VenueSearchResult {
    +UUID venueId
    +int distanceMeters
    +Long indicativePricePaise
    +AvailabilityHint availability
  }
  class DiscoveryService {
    +search(query)
  }
  class GeoSearchPort {
    <<interface>>
    +findPublished(query)
  }
  DiscoveryService --> NearbyQuery
  DiscoveryService --> VenueSearchResult
  DiscoveryService --> GeoSearchPort
```

### Sequence

```mermaid
sequenceDiagram
  actor Client
  participant Search as Discovery query service
  participant Redis
  participant PG as PostGIS projection
  Client->>Search: GET /discovery/venues with location and optional sport
  Search->>Redis: Read query cache
  alt Fresh hit
    Redis-->>Search: Candidate page
  else Miss or Redis unavailable
    Search->>PG: Query indexed candidates in a bounded read
    PG-->>Search: Ordered candidates and freshness
  end
  Search-->>Client: 200 items, nextCursor, asOf
```

Discovery owns the offer projection and applies source revisions in order. Search reads authoritative publication and approval from Catalog before paging. Use indexed PostGIS geography radius filtering and stable keyset pagination for distance and price orders. Redis misses and failures fall back to bounded PostgreSQL reads. Availability and prices are indicative.

## Slots

### Components

```mermaid
flowchart LR
  http["Court slots and maintenance HTTP adapter"] --> slots["Availability service"]
  slots --> schedule["Venue Catalog schedule port"]
  slots --> claims["Booking active claim query port"]
  slots --> write["Booking maintenance command port"]
  slots --> store["Availability projection port"]
  store --> pg[("Availability-owned PostgreSQL tables")]
```

### Classes

```mermaid
classDiagram
  class SessionDefinition {
    +UUID slotId
    +UUID courtId
    +Instant startsAt
    +Instant endsAt
    +Set sportIds
  }
  class AvailabilityService {
    +getSlots(courtId, from, to)
    +regenerate(courtId, scheduleVersion)
    +requestMaintenance(command)
  }
  class InventoryClaimQuery {
    <<interface>>
    +activeClaims(courtId, interval)
  }
  class MaintenancePort {
    <<interface>>
    +claimMaintenance(courtId, interval)
  }
  AvailabilityService --> SessionDefinition
  AvailabilityService --> InventoryClaimQuery
  AvailabilityService --> MaintenancePort
```

### Sequence

```mermaid
sequenceDiagram
  actor Client
  participant Slots as Availability service
  participant Catalog as Venue Catalog
  participant Booking as Booking query port
  Client->>Slots: GET /courts/{courtId}/slots
  Slots->>Catalog: Read published court, zone and schedule version
  Slots->>Booking: Read authoritative active and unexpired claims
  alt Court visible and inputs valid
    Slots-->>Client: 200 sessions and asOf
  else Court hidden or time range invalid
    Slots-->>Client: 404 or 422
  end
```

The [PS-051 slot inventory LLD](slot-inventory.md) defines the configurable fixed-duration grid, DST rules, effective slot states, and pricing and transaction boundaries. It retains stable per-court slot IDs, advisory reads, the 31-day read window, and Booking's independent PostgreSQL overlap enforcement.

## Bookings

The approved [PS-061 booking engine LLD](booking-engine.md) details the aggregate and booking items, hold lifecycle, retry semantics, and MVP cancellation policy.

### Components

```mermaid
flowchart LR
  http["Quote, booking, walk-in and cancellation HTTP adapter"] --> app["Booking application service"]
  app --> quote["Pricing quote port"]
  app --> scope["Venue and partner query ports"]
  app --> db["Booking repository, claim guard and outbox ports"]
  verified["Verified payment event"] --> app
  expiry["Hold expiry worker"] --> app
  db --> pg[("Booking-owned PostgreSQL tables")]
```

### Classes

```mermaid
classDiagram
  class Booking {
    +UUID bookingId
    +BookingStatus status
    +BookingChannel channel
    +Instant holdExpiresAt
    +long totalPaise
    +confirm()
    +expire()
    +cancel()
  }
  class CourtClaim {
    +UUID claimId
    +UUID courtId
    +Instant startsAt
    +Instant endsAt
    +ClaimKind kind
    +ClaimState state
  }
  class QuoteSnapshot {
    +UUID quoteId
    +long amountPaise
    +Instant expiresAt
  }
  class CourtGate {
    +UUID courtId
    +boolean acceptsClaims
  }
  Booking "0..1" --> "*" CourtClaim
  Booking --> QuoteSnapshot
  CourtGate "1" --> "*" CourtClaim
```

### Sequence

```mermaid
sequenceDiagram
  actor Customer
  participant Pricing
  participant Booking
  participant PG as PostgreSQL
  Customer->>Pricing: POST /booking-quotes for consecutive slots
  Pricing-->>Customer: 201 quote snapshot and expiry
  Customer->>Booking: POST /bookings with quote and idempotency key
  Booking->>Pricing: Read owned immutable quote
  Booking->>PG: Begin and lock court gate
  Booking->>PG: Recheck scope, quote expiry, unused quote and eligible claims
  alt All claims available
    Booking->>PG: Insert hold, claims, idempotency result and outbox, commit
    Booking-->>Customer: 201 PENDING_PAYMENT and expiry
  else Claim overlap or expired or consumed quote
    Booking->>PG: Roll back
    Booking-->>Customer: 409 SLOT_UNAVAILABLE, QUOTE_EXPIRED, or QUOTE_ALREADY_USED
  end
```

A quote binds a customer to one physical court, one sport, and consecutive slots. Compare the snapshot, scope, current eligibility, and expiry at hold creation. Use the Booking-owned court gate for inventory-affecting catalog mutations, holds, walk-ins, maintenance, expiry, confirmation, and cancellation. Acquire the gate before booking or claim row locks, with stable ID order when several rows are involved. Enforce overlap independently in PostgreSQL using the proposed GiST exclusion constraint over active claims. Retire expired claims under the court gate before checking conflicts; keep the expiry transition and associated events atomic. Pending customer holds start in `PENDING_PAYMENT`; a walk-in starts `CONFIRMED` after venue authorization and records its price without implying an online payment. Terminal cancellation or expiry releases the claim in the same commit. Complete bookings after their session ends under a scheduled lifecycle rule. A cancellation uses the persisted policy snapshot and emits an eligible refund request with a stable ID. Refund completion belongs to Payments. PS-061 defines the hold duration and cancellation cutoff. The court-edit policy remains separate.

## Payments

See the [PS-071 payment design](payment.md) for provider ports, payment and refund state transitions, late captures, reconciliation, and failure cases.

### Components

```mermaid
flowchart LR
  api["Checkout and status HTTP adapter"] --> payment["Payment application service"]
  callback["Razorpay raw webhook adapter"] --> inbox["Webhook receipt service"]
  inbox --> db["Payment repository and outbox ports"]
  worker["Order, verification and refund workers"] --> payment
  payment --> booking["Booking checkout eligibility port"]
  payment --> gateway["Provider-neutral payment gateway ports"]
  payment --> db
  gateway --> razorpay["External Razorpay API"]
  db --> pg[("Payment-owned PostgreSQL tables")]
```

### Classes

```mermaid
classDiagram
  class PaymentOrder {
    +UUID paymentId
    +UUID bookingId
    +long amountPaise
    +String providerOrderId
    +PaymentStatus state
  }
  class WebhookReceipt {
    +String providerEventId
    +Instant receivedAt
    +ReceiptStatus state
  }
  class RefundOperation {
    +UUID refundId
    +long amountPaise
    +RefundStatus state
  }
  class PaymentGateway {
    <<interface>>
    +createOrder(operation)
    +fetchPayment(reference)
    +submitRefund(operation)
  }
  class PaymentWorker {
    +createOrder(intent)
    +verifyReceipt(receipt)
    +reconcileRefund(refund)
  }
  PaymentOrder "1" --> "*" RefundOperation
  PaymentOrder "0..1" --> "*" WebhookReceipt
  PaymentWorker --> PaymentOrder
  PaymentWorker --> PaymentGateway
```

### Sequence

```mermaid
sequenceDiagram
  actor Customer
  participant Payment as Payments
  participant Razorpay
  participant DB as Payment PostgreSQL
  participant Booking
  Customer->>Payment: POST /bookings/{bookingId}/payment-orders
  Payment->>Booking: Check actor, active hold and expected amount
  Payment->>DB: Commit payment intent and order work
  Payment-->>Customer: 202 payment resource to poll
  Payment->>Razorpay: Create order outside a DB transaction
  Payment->>DB: Commit provider order reference or unknown result
  Razorpay->>Payment: POST signed webhook with event ID
  Payment->>DB: Commit deduplicated receipt and verification work
  Payment-->>Razorpay: 204 after durable receipt
  Payment->>Razorpay: Verify captured payment details
  Payment->>DB: Commit verified outcome and outbox
  DB-->>Booking: Deliver PaymentCaptured at least once
  alt Active and unexpired hold
    Booking->>Booking: Commit confirmation under court gate
  else Hold expired or cancelled
    Booking->>Booking: Keep replacement claims and request reconciliation
  end
```

Payments owns durable order and refund identities, provider references, and webhook receipt deduplication. One payment resource per hold provides a stable polling URL. Create the provider order outside the transaction. If the result is ambiguous, enter `ORDER_UNKNOWN` and reconcile by provider reference or supported idempotency semantics before any further financial action. Publish checkout details only when the order is known and the hold remains eligible. Verify signature against raw bytes before parsing, deduplicate by provider account and event ID, and acknowledge only after a durable receipt. Reject malformed or invalidly signed deliveries. Verify captured state, IDs, amount, and currency before emitting `PaymentCaptured`. Use monotonic transitions so stale provider events cannot regress a captured or refunded state. The draft confirms only while the hold is still active when Booking applies the verified event; a payment recorded before expiry but delivered late is reconciled. PS-071 defines the deadline boundary and reconciliation outcomes. For cancellations and late captures, persist refund intent before calling Razorpay; query uncertain outcomes, prevent refund totals from exceeding the captured amount, and publish verified refund transitions. Reject unmatched or mismatched evidence from the booking path and retain it for operations. [Razorpay webhook validation](https://razorpay.com/docs/webhooks/validate-test/)

## Notifications

### Components

```mermaid
flowchart LR
  events["Booking and refund outbox events"] --> intake["Notification event consumer"]
  status["Notification status HTTP adapter"] --> query["Notification query service"]
  query --> scope["Booking ownership query port"]
  intake --> db["Intent and attempt repository port"]
  query --> db
  worker["Delivery worker"] --> db
  worker --> transport["Email or SMS delivery port"]
  db --> pg[("Notification-owned PostgreSQL tables")]
```

### Classes

```mermaid
classDiagram
  class NotificationIntent {
    +UUID notificationId
    +UUID sourceEventId
    +UUID bookingId
    +Channel channel
    +DeliveryStatus status
  }
  class DeliveryAttempt {
    +UUID attemptId
    +Instant nextAttemptAt
    +AttemptStatus status
  }
  class DeliveryPort {
    <<interface>>
    +send(message, deliveryIdentity)
  }
  class DeliveryWorker {
    +deliverDueAttempt()
    +reconcileUnknownOutcome()
  }
  NotificationIntent "1" *-- "*" DeliveryAttempt
  DeliveryWorker --> NotificationIntent
  DeliveryWorker --> DeliveryPort
```

### Sequence

```mermaid
sequenceDiagram
  participant Outbox
  participant Notify as Notification consumer and worker
  participant PG as Notification PostgreSQL
  participant Provider as Messaging provider
  Outbox-->>Notify: BookingConfirmed or RefundUpdated
  Notify->>PG: Insert intent by event, recipient and channel, commit
  Notify->>PG: Claim due attempt and commit lease
  Notify->>Provider: Deliver outside transaction using stable identity
  alt Provider accepts delivery
    Notify->>PG: Persist provider acceptance
  else Retryable failure or known rejection
    Notify->>PG: Schedule bounded retry or record terminal failure
  else Unknown delivery outcome
    Notify->>PG: Reconcile or park attempt before retry
  end
```

Notifications owns intents, delivery attempts, and retry state. Derive the stable identity from source event, recipient, notification kind, and channel. Resolve recipient and venue-local display data via scoped ports. Revalidate source state before sending scheduled reminders, so cancellation suppresses reminders that have yet to be sent. Treat provider acceptance and delivery as separate states. Persist a claim before each provider call and finalize only for the active attempt. Unknown outcomes use provider lookup or idempotency if supported; otherwise park for review when sending again risks a duplicate. The status read shows only the booking owner's delivery summaries. It omits recipient addresses, provider references, and message content. Notification failures do not roll back bookings or refunds.

## Internal handoffs and transaction boundaries

| Producer | Contract | Committed effect and consumer |
|---|---|---|
| Catalog | `CourtScheduleChanged` with court ID, venue ID, and schedule version | Catalog commits the event with its change. Slots applies the version to regenerated sessions. Discovery updates its published projection from catalog and availability events. |
| Pricing | `QuoteReader.get(quoteId, accountId)` | Returns an immutable snapshot scoped to its customer. Booking copies the snapshot, rechecks expiry, and enforces single use of the quote ID in the hold transaction. An identical retry uses the original idempotency result. |
| Booking | `CheckoutEligibility.read(bookingId, accountId)` | Returns booking ID, expected amount, currency, expiry, and payable status. Payments rechecks before exposing checkout. Booking remains the final authority on confirmation. |
| Payments | `PaymentCaptured` with payment ID, booking ID, amount, currency, and capture evidence reference | Payments commits verified state with the event. Booking applies or rejects it under the court gate and records the consumed event ID. |
| Booking | `RefundRequested` with stable operation ID, booking ID, cancellation or late-capture reason, and amount when determined | Booking commits the request with its state or reconciliation decision. Payments validates against the captured balance and durably schedules the provider action. |
| Booking and Payments | `BookingConfirmed`, `BookingCancelled`, and `RefundUpdated` | Notifications commits one intent per event, recipient, notification kind, and channel. Its delivery transaction remains separate from both source modules. |

| Aggregate | Allowed transitions in this slice |
|---|---|
| Booking | `PENDING_PAYMENT → CONFIRMED, EXPIRED, CANCELLED`. `CONFIRMED → COMPLETED, CANCELLED` when the applicable policy permits it. Walk-ins enter `CONFIRMED`. Confirming retains claims, while expiring or cancelling releases them. |
| Payment order | `ORDER_PENDING → ORDER_READY, ORDER_UNKNOWN, FAILED`. `ORDER_UNKNOWN → ORDER_READY, FAILED` only after reconciliation. `ORDER_READY → CAPTURED, FAILED` based on verified provider state. A known decline on one checkout attempt is distinct from terminal order failure. |
| Refund operation | `PENDING → SUBMITTED, UNKNOWN, FAILED`. Verified provider evidence resolves `SUBMITTED` or `UNKNOWN` to `SUCCEEDED` or terminal `FAILED`. Retry transient errors under the existing operation ID. |

## Failure and verification matrix

| Scenario | Expected result | Implementation check |
|---|---|---|
| Refresh replay and cross-venue access | Session family revoked on replay; other venues stay hidden | Concurrent refresh, disabled account, and two-partner authorization fixtures |
| Venue retirement versus new booking | One transaction wins under the same court gate; a retired court cannot acquire a claim | PostgreSQL lock-order and concurrency tests |
| Redis down, stale search, or duplicate projection event | Bounded authoritative read or `503`; older projection versions cannot regress state | Redis outage plus PostGIS query, keyset pagination, and replay tests |
| Adjacent or overlapping court intervals | Adjacent intervals succeed; overlapping intervals across sports and channels conflict | PostgreSQL exclusion-constraint tests with separate connections |
| Hold expiry and partial multi-slot write | Expiry releases active claims once; a failed hold leaves no partial claim | Transaction rollback and concurrent expiry, cancellation, and hold tests |
| Razorpay duplicate, spoofed, mismatched, or late event | No duplicate financial side effects; late capture enters reconciliation | Raw-signature fixtures, reordered callbacks, provider timeout, and crash recovery tests |
| Notification worker crash or provider timeout | Intent deduplicates; attempt recovers by lease or enters review | Outbox replay and delivery timeout test with a deterministic fake gateway |

## Decisions to confirm

Confirm hold and cancellation policies, the late-capture cutoff when verified work is queued, supported sport and operating-hours edits, local-clock ambiguity rules, token and idempotency retention, search stale-data policy, provider reconciliation capabilities, and notification channels. Validate concurrency and contracts against a real PostgreSQL instance and provider fixtures before marking implementation ready.

## Administrator dashboard (PS-083)

The Administration workspace shows platform-wide account, venue and booking
counts, payment exceptions, and the operational backlog. Access requires
an active platform administrator session. Each successful summary or page
read commits an access record in `administration.dashboard_access` with
the actor ID, section, page and UTC timestamp. Authentication and validation
failures leave the access table unchanged.

Summary counts are evaluated against one PostgreSQL snapshot. Payment
exceptions distinguish open findings from capture review records. Capture
review records are retained because that source has no resolution state.
Operational backlog counts cover expired holds awaiting release, received
capture-related webhooks and unresolved refunds. These counts describe
work in the database at the snapshot time.

The detail endpoints return up to 100 recent venues, bookings, or payment
exceptions per page. Pages use deterministic newest-first ordering.
Concurrent inserts can move records between offset pages. Responses use
`Cache-Control: no-store` and exclude customer contacts, provider
identifiers and raw payment payloads.

## Support and dispute cases (PS-088)

Customers can open and track cases for bookings they own. Payment cases must
reference a local payment order belonging to the same booking. PostgreSQL
enforces that relationship. A missing or out-of-scope reference returns 404.
The case records a support request. Payment and refund state changes retain
their existing authorization and processing workflows.

| Method and route | Input and result |
| --- | --- |
| `POST /api/v1/me/support-cases` | `bookingId`, `category` (`BOOKING` or `PAYMENT`), `subject`, `description`, and `paymentId` for payment cases. Returns 201 with a case and Location header. |
| `GET /api/v1/me/support-cases` or `GET /api/v1/admin/support-cases` | Paginated cases. |
| `GET {case-list-route}/{caseId}` | Case detail with status, version, references and UTC timestamps. |
| `GET {case-list-route}/{caseId}/history` | Paginated comments and changes, newest first. The customer view identifies actors by role. |
| `POST {case-list-route}/{caseId}/comments` | `message`, with 204 on success. Both roles see replies on that case. |
| `PATCH /api/v1/admin/support-cases/{caseId}/status` | `status` and `expectedVersion`. Returns the updated case. |

Lists accept zero-based `page` and `size` from 1 to 100 and return
`items` and `hasNext`. Creation and comments require `Idempotency-Key`.
Reusing a key with a different request returns 409. Responses use
`Cache-Control: no-store`.

Administrators can move an open case to in progress or resolved, move an
in-progress case to resolved, and reopen or close a resolved case. Closed
cases preserve history and reject new comments. Updates use row locks and
status versions. Creation, comments, and status changes retain their actor
and timestamp in the same transaction.
## Activity reporting (PS-089)

| Scope | JSON endpoint | CSV endpoint |
| --- | --- | --- |
| Venue owner | `GET /api/v1/partner/venues/{venueId}/reports/activity` | Same path with `.csv` |
| Administrator | `GET /api/v1/admin/reports/activity` | Same path with `.csv` |

Both formats require ISO dates `from` (inclusive) and `until` (exclusive), with a maximum range of 93 days. Venue-specific reports use the venue's configured time zone. Administrators can supply `venueId` for that same scope or omit it for a platform-wide UTC report. Owner access requires active ownership. A venue outside the owner's scope returns 404. Exports exceeding 10,000 courts return 422.

Each report reads one PostgreSQL snapshot and returns totals and per-court figures. Booking activity counts records by scheduled booking start and current status. Gross booking value sums the original totals of confirmed and completed bookings before refunds and fees. Occupancy is booked slots divided by bookable generated slots, with no percentage when the denominator is zero. The denominator includes confirmed and completed booking inventory and excludes other slots that are inactive, blocked by an active maintenance claim, or covered by an active closure. Refunds count verified successful refunds by verification time, including refunds for bookings outside the selected period. Amounts are exact integer paise and JSON represents them as strings.

CSV is a UTF-8 attachment with `TOTAL` and `COURT` rows. Venue and court labels are escaped as CSV fields and receive a text prefix when they could be interpreted as spreadsheet formulas.
