# PS-061 — Booking engine low-level design

**Status** Approved. [ADR 0002](../adr/0002-postgresql-court-inventory.md) governs court exclusivity. [ADR 0003](../adr/0003-payment-reconciliation-and-outbox.md) governs provider verification and financial reconciliation. The [slot inventory LLD](slot-inventory.md) defines court grids and calendar eligibility. The [OpenAPI contract](openapi.yaml) describes the proposed booking routes.

## Aggregate and ownership

| Record | Responsibility |
| --- | --- |
| Booking | Root with booking ID, channel, customer or operator, physical court, sport, status, UTC bounds, hold deadline, currency, exact total, and version. Captures the consumed quote ID for online bookings and the applicable cancellation policy snapshot. |
| Booking item | One immutable row per selected slot with slot ID, start and end, sequence, court ID, and quoted amount in paise. Store the Pricing rule revision or walk-in price reference where applicable. The root total equals the ordered item sum. Composite references constrain items to the same court. Keep items after release for receipts and audit. |
| Court claim | One Booking-owned claim covers the full consecutive item interval. Existing V19 claims use `HELD`, `BOOKED`, and `MAINTENANCE`. Extend them with a unique booking reference for customer and walk-in claims. Keep one physical-court exclusion constraint across every channel. |
| Policy snapshot | Versioned policy identity, venue-local policy provenance, cutoff converted to a UTC instant, customer cancellation eligibility and refund calculation, plus the separate venue cancellation rule. Copy these values at reservation or walk-in creation. |
| Operation receipt and outbox | Durable request fingerprint, operation outcome, and events committed with the owning state transition. Payments owns charges, evidence, refund attempts, and financial status. |

An online booking redeems one customer-owned quote exactly once. All items must exist, be ordered and consecutive, and share a court and enabled sport. Use `[start,end)` UTC bounds and verify customer, sport, calendar, closures and grid under the Booking-owned court gate. Availability and Redis are advisory. Compare quote expiry against database time, and copy the immutable quote amounts and selection. The selected cells become one claim, so competing sports, walk-ins, and maintenance cannot use the same interval. A walk-in starts confirmed after venue authorization and records its exact price separately from any online capture.

## State machine

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT: Online hold created
    [*] --> CONFIRMED: Authorized walk-in
    PENDING_PAYMENT --> CONFIRMED: Verified capture and live hold
    PENDING_PAYMENT --> EXPIRED: Hold deadline reached
    PENDING_PAYMENT --> CANCELLED: Authorized abandonment before expiry
    CONFIRMED --> CANCELLED: Policy permits cancellation
    CONFIRMED --> COMPLETED: Session ended
    EXPIRED --> [*]
    CANCELLED --> [*]
    COMPLETED --> [*]
```

| Transition | Guard and atomic effects |
| --- | --- |
| Reserve | Quote is owned, unused, unexpired, and still eligible. All items start in the future and no active claim overlaps. Insert root, items, `HELD` claim, idempotency receipt, and event together. |
| Confirm | The accepted provider capture matches order, amount, currency, and booking. Booking is `PENDING_PAYMENT` and database time is strictly before its hold deadline. Update the existing claim to `BOOKED` and record the applied capture and confirmation event. |
| Expire | Booking is `PENDING_PAYMENT` at or after its hold deadline. Mark expired, release its claim, and record expiry in the same commit. |
| Cancel | Validate actor, current state, and applicable stored policy after locking. Mark cancelled, release the claim, write cancellation audit and outbox events, and record any refund intent atomically. |
| Complete | Confirmed session ends at or before database time. Mark complete and release the ended claim. Preserve evidence and items. |

The hold defaults to **five minutes**, is configurable, and ends no later than the first slot start. At exact equality the hold is expired. Quote validity gates redemption, and the hold has its own deadline once created. A terminal booking never acquires another claim. A verified capture delivered too late or after cancellation goes to reconciliation. It never revives a terminal booking or changes a replacement reservation. Refund progress is tracked separately from booking status.

## Transactions and retries

1. Authorize the actor against the target and acquire the physical court gate before locking booking or claim rows. If more than one court is involved in a venue operation, acquire gates in stable court-ID order. Read database time after acquiring gates. Use one timestamp for all decisions in the transaction.
2. Before attempting a new claim, expire overdue holds on that court and release their claims under the same gate. The partial GiST exclusion rejects overlapping unreleased claims even if an application check is missed. An exclusion violation rolls back the attempted reservation and returns `409 SLOT_UNAVAILABLE`. Mapping failures must happen outside the rolled-back transaction.
3. Scope HTTP idempotency to authenticated actor, operation and normalized route target. The reservation target is the bookings collection, with the quote ID in the fingerprint. The cancellation target is the booking ID, with the reason in the fingerprint. Store the key, canonical request hash and successful response with the write. An identical retry replays the original result, and a different payload with that key returns `409 IDEMPOTENCY_MISMATCH`. Recheck authorization before replay. The original reservation response can contain an already-expired deadline. A current booking read supplies the current state. Rollback releases the idempotency record and the quote remains eligible if no booking was committed. A distinct key cannot redeem a quote already attached to a booking.
4. Payment events deduplicate by provider account and verified capture ID, with one applied capture per booking. Refund intent uses a stable operation ID derived from the booking and cancellation or reconciliation cause. Duplicate deliveries replay the logical outcome. A different successful capture for an already confirmed booking enters reconciliation independently.
5. Keep Razorpay calls outside inventory transactions. The expiry worker discovers due bookings without first locking booking rows, then acquires the associated court gate and rechecks each candidate. Worker retries are harmless, and the reservation path can release expired claims before the worker runs.

## MVP cancellation policy

| Scenario | Rule |
| --- | --- |
| Customer abandons a live hold | The booking owner may cancel until expiry, independent of the confirmed-booking cutoff. Release the claim immediately. Any later verified capture is reconciled for a full refund. |
| Customer cancels a confirmed online booking | Allow cancellation at or before **24 elapsed hours before** the first slot starts. The exact cutoff is inclusive. Refund the full verified amount applied to that booking. After the cutoff, reject self-service cancellation without releasing inventory. |
| Venue cancels a confirmed booking or walk-in | An authorized owner or manager for the booking venue can cancel before the first slot starts with an audited reason. Refund the full applied online capture. Offline walk-in settlement remains with the venue. |
| Pending hold reached its deadline | Apply expiry instead of cancellation. A cancellation retry after a successful cancellation returns the original result. Completed and expired bookings cannot transition to cancelled. |

Resolve online entitlement from the stored policy snapshot. Changes to venue policy do not reprice or alter prior bookings. Calculate refunds as integer paise, capped at the verified captured and unrefunded amount. The MVP handles cancellation of whole bookings before the session starts. Escalated exceptions require an audited operations workflow.

## Reservation

```mermaid
sequenceDiagram
    actor Customer
    participant Pricing
    participant Booking
    participant DB as PostgreSQL
    Customer->>Pricing: Quote consecutive sessions
    Pricing-->>Customer: Immutable quote and expiry
    Customer->>Booking: Reserve with quote ID and idempotency key
    Booking->>DB: Acquire scoped receipt, then lock the court for a new request
    Booking->>DB: Expire overdue holds and recheck quote and inventory
    alt Quote valid and all items available
        Booking->>DB: Commit booking, items, hold claim and receipt
        Booking-->>Customer: 201 pending payment with hold deadline
    else Conflict or invalid quote
        Booking->>DB: Roll back attempted reservation
        Booking-->>Customer: Conflict with refresh guidance
    end
```

## Confirmation

```mermaid
sequenceDiagram
    participant Razorpay
    participant Payments
    participant Booking
    participant DB as PostgreSQL
    Razorpay->>Payments: Payment evidence
    Payments->>Razorpay: Verify provider outcome as required
    Payments->>DB: Commit verified capture and outbox event
    Payments-->>Booking: Deliver verified capture
    Booking->>DB: Lock court gate and load booking and claim
    alt First matching capture and hold still live
        Booking->>DB: Commit confirmation and convert HELD claim to BOOKED
    else Late or additional capture
        Booking->>DB: Commit reconciliation intent
    else Replay of applied capture
        Booking->>DB: Preserve original outcome
    end
```

## Expiry

```mermaid
sequenceDiagram
    participant Worker as Expiry worker or new reservation
    participant Booking
    participant DB as PostgreSQL
    Worker->>Booking: Process due hold candidate
    Booking->>DB: Lock court gate then booking and claim
    alt Still pending and database time reached deadline
        Booking->>DB: Commit EXPIRED, claim release and event
    else Already transitioned or still live
        Booking-->>Worker: No lifecycle change
    end
```

## Cancellation

```mermaid
sequenceDiagram
    actor Requester
    participant Booking
    participant DB as PostgreSQL
    participant Payments
    Requester->>Booking: Cancel booking with idempotency key
    Booking->>DB: Lock court gate and recheck actor and stored policy
    alt Cancellation allowed
        Booking->>DB: Commit CANCELLED, release, audit and refund intent if due
        Booking-->>Requester: Cancellation accepted
        DB-->>Payments: Deliver refund intent after commit
    else Cutoff exceeded or state disallows cancellation
        Booking-->>Requester: Return policy or state conflict
    end
```

## Implementation verification

- Race two quotes for overlapping slots, including across sports and against walk-ins and maintenance. Verify that adjacency is allowed, and a failed multi-slot selection reserves none of its cells.
- Race expiry, cancellation and verified confirmation under independent transactions. Exercise exact cutoff and expiry instants, duplicate delivery, provider mismatch and late capture after resale. Confirm that the replacement claim survives.
- Repeat a booking or cancellation after a simulated lost response. Verify request mismatch handling, quote uniqueness, one applied capture, durable outbox records and a single refund intent.
- Exercise owner and venue membership isolation, refund caps, policy changes after reservation, and receipt integrity after slot regeneration.

## Booking persistence (PS-062)

Flyway V22 creates `booking.bookings`, `booking.booking_items`,
`booking.slot_holds` and `booking.idempotency_records`. Each item keeps its
original slot, interval and price in paise, with currency on the booking. The
original hold deadline is immutable. Claim changes record its lifecycle. The
idempotency key is scoped to the actor, operation and route target. The command
layer must map collection targets to a stable UUID per operation.

Deferred checks validate item coverage, aggregate price, the linked court claim
and the hold when the transaction commits. The existing court claim exclusion
constraint continues to arbitrate physical court reservations. V19 court claims
without a booking link remain valid. V22 adds a unique key to availability slots
for the composite foreign key that validates an item's slot identity and interval.

The pricing module will own quote lookup and validation when the quote store is
introduced. V22 reserves each quote ID for a single booking.

## Atomic reservation command (PS-063)

`ReserveSlots` is the internal application entry point for a customer hold.
Its caller supplies the authenticated customer ID and a quote loaded from
trusted server-side sources. The command checks quote ownership, expiry and
single use. The quote store and public endpoint are outside this change.

The transaction first acquires the scoped idempotency record, then locks the
physical court gate and the selected inventory rows in start-time and ID order.
It checks active inventory against the current schedule, closures and court sport
eligibility. All selected slots must be consecutive and on the same court. PostgreSQL
time bounds the configurable hold (`playslot.booking.hold-duration`, default
five minutes) by the first slot start. Overlapping expired holds are released
within the transaction. A single interval claim covers all items, and the
database exclusion constraint rejects overlaps across claim types and sports.
A rejected reservation rolls back the booking, items, hold and receipt together.


## Temporary holds and checkout (PS-064)

Set `PLAYSLOT_BOOKING_HOLD_DURATION` to an ISO-8601 duration such as `PT5M`.
The pending booking stores a deadline calculated from PostgreSQL time and
capped at the first slot start. Changing the setting affects new holds.

The internal `FindActiveHold` operation scopes checkout to the authenticated
customer and returns the stored amount, currency and deadline while the
booking is pending and its claim is live. PostgreSQL time determines expiration
even if the booking still says pending. A retry of the original reservation
can replay its historical receipt, so checkout should use the current hold read.

Flyway V23 requires online bookings to start pending payment. When a verified
payment consumer later sets a booking to confirmed, PostgreSQL checks the
persisted hold and rejects the transition at or after its deadline. The payment
consumer should acquire the physical court gate first and convert the existing
claim in the same transaction. A late capture must follow the reconciliation
flow in ADR 0003.


## Background hold expiry (PS-065)

The worker runs every 30 seconds by default and releases up to 100 holds per
tick. Configure it with `PLAYSLOT_BOOKING_EXPIRY_ENABLED`,
`PLAYSLOT_BOOKING_EXPIRY_DELAY_MS`, and `PLAYSLOT_BOOKING_EXPIRY_BATCH_SIZE`.

Each transaction selects an overdue claim in deadline and booking ID order.
It takes the physical court gate with `FOR UPDATE SKIP LOCKED`, so instances
can process different courts and a busy court can retry on the next tick.
After locking, it rechecks the booking, claim and stored deadline against
PostgreSQL time. Releasing the claim and setting the pending booking to
`EXPIRED` commit together. Confirmation takes the same court gate and V23
still rejects a late confirmation. Booking history and the original hold
deadline are retained. Failed transactions can be retried on the next scan.

The V24 partial index covers unreleased booking holds. The counters
`playslot.booking.expiry.released` and `playslot.booking.expiry.failures`
report committed releases and failed ticks.


## Reservation retries (PS-066)

The reserve command uses the authenticated customer, the `RESERVE` operation
and the bookings collection as its key scope. The only request field in the
reservation payload is the immutable quote ID. Its canonical UUID string is
hashed with SHA-256. Quote ownership is checked before reading or acquiring a
receipt. The fingerprint format and stored result are compatible with existing
reservation receipts.

At PostgreSQL `READ COMMITTED`, the receipt insert waits for any transaction
using the same scoped key. After a winner commits, a separate statement reads
its receipt. An identical request returns the original booking ID and hold
deadline, and a different quote yields `IDEMPOTENCY_MISMATCH`. A rollback removes
the attempted receipt with the booking writes, so a waiting retry can acquire
the key. A different key still cannot redeem the same quote again. Use the
checkout hold read for current status and expiry.


## Booking reads (PS-067)

Customers list their bookings at `GET /api/v1/bookings` and read details at
`GET /api/v1/bookings/{bookingId}`. Partners with active owner, manager or
operator membership use the venue's `reservations` collection under
`/api/v1/partner/venues/{venueId}`. A booking detail in that collection must
belong to the venue in the route. Platform exception access remains a separate
audited administration workflow.

Lists default to 20 items and accept a limit up to 100. Pagination sorts by
booking creation time and ID, newest first. The continuation cursor carries the
first page's timestamp and is scoped to the caller and collection. Authorization
and query scope are reapplied on every request. Out-of-scope resources return
404, and private responses use `Cache-Control: no-store`.

The same allowlisted DTO serves both roles. It contains booking and inventory
identifiers, session and hold times, status, venue timezone and exact total
paise. It omits customer contact data, provider data, policy snapshots and
internal request metadata. Venue withdrawal leaves historical reservations
accessible to their authorized readers.


## Cancellation workflow (PS-068)

`POST /api/v1/bookings/{bookingId}/cancellations` requires an idempotency key
and a reason code. The booking customer may cancel a live hold or an eligible
confirmed online booking. Active venue owners and managers can cancel
confirmed reservations before the first slot starts. Authorization is checked
again after acquiring the court gate and before replaying a receipt.

`PLAYSLOT_CANCELLATION_CUSTOMER_CUTOFF_HOURS` defaults to 24 elapsed hours.
`PLAYSLOT_CANCELLATION_CUSTOMER_ALLOWED` defaults to true for confirmed online
bookings. New reservations capture both defaults in the immutable policy
snapshot, with explicit quote policy fields taking precedence. Older snapshots
without those fields use the configured defaults. A cancellation at the cutoff
is eligible if the booking has yet to start. An overdue pending hold follows
expiry and returns a booking state conflict.

The transaction releases the existing claim, marks the booking cancelled,
writes the immutable audit row, and stores the response with its scoped
request fingerprint. It also appends `BOOKING_CANCELLED` and, for confirmed
online bookings, `REFUND_REQUIRED` using unique event identities. The refund
consumer must resolve the verified capture and refundable amount from payment
records before calling the provider. A pending cancellation has no known
capture and leaves any late capture to payment reconciliation.


## Customer checkout (PS-069)

The browser sends a court, sport and consecutive slot IDs to
`POST /api/v1/booking-quotes`. Booking checks current inventory and uses
Pricing to resolve each line amount and revision. V27 stores the customer-owned
quote and its five-minute deadline. Quoting does not place a hold. The customer
uses the quote ID with `POST /api/v1/bookings`; Booking then rechecks current
inventory under the court gate and uses the existing idempotent reservation
transaction. A customer can recover a successful reservation by retrying the
same quote and reservation key after an ambiguous response.

Checkout displays the quoted line amounts. After reservation, the status
screen shows the server hold deadline and refreshes pending status. Availability
conflicts link back to the venue to choose new sessions. Booking history uses the
customer cursor API. The flow ends in pending payment until payment integration
is available.


## PostgreSQL concurrency verification (PS-070)

From `backend/`, run the focused suite with Docker available.

```text
mvn -B -ntp -Pci-migrations -Dmanagement.health.mail.enabled=false -Dit.test=BookingConcurrencyIT verify
```

Testcontainers starts a disposable PostGIS database and Flyway applies the production migrations.

The suite uses independent transactions and checks committed active court
claims for single-slot contention across sports, overlapping multi-slot
selections, duplicate keys, expiry versus confirmation, and cancellation
versus resale. It verifies that a losing request leaves no booking items or
receipt, and that cancellation replay leaves the replacement claim intact.
Payment confirmation is exercised at the database boundary.

## Owner dashboard (PS-081)

The Overview tab calls `GET /api/v1/partner/venues/{venueId}/dashboard`.
The caller needs the platform partner role and active owner membership of
the selected venue. Every metric and upcoming reservation uses that venue
scope. Responses contain booking and court information without customer
contact details and use `Cache-Control: no-store`.

The period covers today and the next six calendar days in the venue time
zone. Upcoming reservations are the first 20 confirmed bookings starting
at or after the snapshot time and before the end of the period. Court
activity counts confirmed and completed bookings by their start date,
including walk-ins. Gross booking value sums their stored booking totals
before refunds and fees. Amounts travel as decimal strings of INR paise
so aggregates retain exact precision in the browser.

Occupancy is the count of slots occupied by confirmed or completed
reservations divided by generated bookable inventory for the period.
Booked slots remain in capacity if later withdrawn. Active unbooked slots
overlapping an active maintenance claim are excluded. Holds contribute
capacity without contributing occupied slots. The overview shows an
empty capacity state when there are no generated bookable slots.

## Owner booking calendar (PS-082)

The Calendar tab reads `GET /api/v1/partner/venues/{venueId}/calendar`
with a venue-local start date and a period of one or seven days. The
endpoint requires an active owner membership. It reads generated court
inventory, live holds, booked claims and scheduled closures in a
single database snapshot. Calendar dates follow the venue time zone
and use half-open time ranges. Expired and released holds leave capacity
available. Scheduled closures appear even where no slots were generated.

A future available slot can be blocked through the existing court-scoped
venue closure workflow. It rechecks conflicts under the court inventory
gate and records an audit event. Removing a block uses the existing
closure cancellation workflow and refreshes the calendar. Historical
slots have no block action.
