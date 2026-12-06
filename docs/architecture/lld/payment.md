# PS-071 — Payment module low-level design

**Status** Proposed for implementation review. [ADR 0003](../adr/0003-payment-reconciliation-and-outbox.md) governs provider verification and outbox delivery. [Booking LLD](booking-engine.md) governs inventory and cancellation policy. The [OpenAPI draft](openapi.yaml) defines the HTTP surface.

## Boundaries and ports

Payment owns provider orders, payment attempts, verified captures, refund intents, webhook receipts and reconciliation. Booking owns holds, court claims, reservation state and cancellation policy. All amounts are integer INR paise. A payment's amount and currency come from the immutable booking total, and the merchant account is pinned when the order intent is created.

| Port | Contract |
| --- | --- |
| Payment application | `requestOrder(actorId, bookingId, key)` creates or replays an order intent. `readPayment(actorId, bookingId, paymentId)` returns scoped payment and refund status. `receiveWebhook(accountRoute, rawBytes, headers)` verifies and records a receipt. |
| Booking application | `findPayableHold(actorId, bookingId)` supplies owner, amount, currency, court and stored deadline. `applyVerifiedCapture(captureRef, bookingId, amount)` applies the capture under the court gate and returns applied, replay, late, extra or mismatch. Booking changes its own state and inventory. |
| Provider order port | `createOrder(account, operationRef, amount)` and `findOrder(account, providerOrderIdOrReference)` return normalized facts or a typed outcome. Reconciliation may have inconclusive lookup results. |
| Provider payment port | `fetchPayment(account, providerPaymentId)` and `listOrderPayments(account, providerOrderId)` return provider facts including order, amount, currency, state and refunded amount. Webhook and browser data can supply lookup IDs. |
| Provider refund port | `submitRefund(account, providerPaymentId, operationRef, amount)` and `findRefund(account, refundIdOrReference)` return normalized refund facts. The adapter reports whether submission can be safely repeated with the original operation reference. |
| Provider webhook adapter | Maps the route to the configured provider account, authenticates the untouched body, and emits a normalized receipt with event ID, object references, event type and a body digest. |

Provider facts carry observation timestamps. Use a closed outcome set for provider operations such as accepted, rejected, unavailable and ambiguous. Keep SDK DTOs, checkout presentation fields, raw signatures and credentials in adapters. MVP uses provider-managed capture. Authorization alone leaves the booking pending. Provider order and refund calls run outside inventory transactions.

```mermaid
flowchart LR
    Web[Customer checkout] --> Api[Payment HTTP adapter]
    Hook[Provider webhook] --> Inbox[Webhook verification and inbox]
    Api --> Payment[Payment application]
    Inbox --> Worker[Verification and reconciliation workers]
    Worker --> Payment
    Payment --> Booking[Booking application ports]
    Payment --> Store[(Payment PostgreSQL tables)]
    Booking --> Claims[(Booking inventory and outbox)]
    Worker --> Provider[Provider order payment and refund adapters]
    Claims --> Worker
```

## Persistence and states

| Record | Identity and invariants |
| --- | --- |
| Payment order intent | Local payment ID, booking ID, account, immutable amount and currency, stable provider operation reference, optional external order ID and UTC audit times. Unique order ID and operation reference per provider account. The MVP allows one logical funded order per booking. Failed or abandoned provider attempts can retry within that order while the hold is live. |
| Payment attempt | An order can have multiple provider payment IDs. Unique on provider account and payment ID. Keep normalized provider state and evidence references for each attempt. Failed attempts remain in history. Provider facts on the same attempt may be corrected by fresher authoritative reads. |
| Verified capture and application | Unique on provider account and payment ID. Preserve verified amount, currency and observed time. Store a unique Booking-owned applied capture per booking and a unique application for each capture. Keep unapplied captures with a reason and a durable reconciliation outcome. |
| Webhook inbox | Unique on provider account and event ID. Store event type, provider object IDs, body digest, ingestion time and processing state. On repeated ID with a different digest, preserve the original, record a security discrepancy and quarantine conflicting evidence. |
| Refund intent | Immutable capture ID, reason, source event or decision, amount and retry reference. Unique operation identity per capture and decision. Keep provider refund IDs unique per account and record each attempt and observation. Serialize refund budget changes on the capture. |
| Reconciliation case and outbox | Persist deduplication key, reason, evidence references, state, retry time and claim lease. An outbox entry commits with its source mutation. Record processed event IDs with effects. Preserve actions taken and operator decisions in an append-only audit. |

Order intent states are `ORDER_PENDING`, `ORDER_READY`, `ORDER_UNKNOWN`, `CAPTURED` and `FAILED`, matching the draft payment view. A failed provider attempt leaves a ready order available until the booking becomes unpayable. `FAILED` describes a definitive order failure. `CAPTURED` describes verified funds and can coexist with an expired or cancelled booking. The booking and refund views supply fulfillment and refund status separately.

```mermaid
stateDiagram-v2
    [*] --> ORDER_PENDING
    ORDER_PENDING --> ORDER_READY: Verified order
    ORDER_PENDING --> ORDER_UNKNOWN: Ambiguous create
    ORDER_PENDING --> FAILED: Definitive rejection
    ORDER_UNKNOWN --> ORDER_READY: Resolve existing order
    ORDER_UNKNOWN --> FAILED: Verify definitive failure
    ORDER_READY --> CAPTURED: Verify captured payment
    ORDER_UNKNOWN --> CAPTURED: Resolve order and verify capture
```

Provider attempts progress through observed authorized, failed or captured facts. An attempt can first be observed as captured. Preserve earlier observations and converge on the latest verified evidence. Once a capture is verified, stale events cannot downgrade it. A refund changes the refund lifecycle while the original capture remains part of the payment history.

## Order creation and webhook processing

1. A customer requests an order through `POST /bookings/{bookingId}/payment-orders`. Check ownership and payable hold through Booking. In one short transaction, claim the scoped idempotency key and persist the order intent and create-order outbox work. Use booking ownership checks on every replay. Return `202` with the payment resource and its relative `Location` polling URL. A different key for the same payable booking resolves the same logical order intent. A ready response exposes only the public checkout fields while the hold is payable. Scope the read route to the actor and both IDs.
2. A worker leases the intent, rechecks whether checkout can proceed and calls the provider outside the transaction. Use the stored order reference for retries. Persist the provider order ID and state in a new transaction using a claim token and expected version. A timeout after sending is `ORDER_UNKNOWN`. Verify the order by durable reference or escalate if lookup is inconclusive. Reuse the same reference when safe. A hold that expires during this work remains expired and checkout details are withheld. Razorpay supports a merchant-unique order receipt. [Razorpay order creation](https://razorpay.com/docs/api/orders/create/)
3. Verify webhook HMAC on the exact raw bytes before parsing. Bind the configured account and environment to the route, enforce size and content-type limits and use constant-time comparison. Support controlled verification-key rotation for in-flight events. On valid supported events, insert the inbox row and verification work atomically before returning `204`. A valid identical duplicate returns `204`. Invalid evidence returns the contract error and a storage failure returns a retryable server error. Recognize that delivery can repeat and arrive out of order. [Razorpay webhook validation](https://razorpay.com/docs/webhooks/validate-test)
4. The verification worker fetches authoritative payment and order facts outside the transaction. Match provider account, payment, order, booking, exact currency and amount against the local order. A signed event or checkout return can trigger verification, and only a verified capture can enter fulfillment. Save the evidence and capture or a reconciliation case in a short transaction. Verification retries and polling converge on the same capture identity. [Razorpay payment lookup](https://razorpay.com/docs/api/payments/fetch-with-id)

## Capture application and booking state

After verification commits, deliver the capture to Booking. Within the shared PostgreSQL transaction, acquire the physical court gate first, then lock and reread the booking and claim. Use database time after locking. Write the Booking capture application, transition, and outcome event atomically. Payment consumes the outcome idempotently in a separate transaction. Payment-only transactions never acquire the court gate while holding a Payment row lock.

| Booking and capture condition | Outcome |
| --- | --- |
| `PENDING_PAYMENT`, matching capture, active hold and database time strictly before deadline | Apply the capture once, convert the existing claim to `BOOKED`, transition to `CONFIRMED` and record the confirmation event. PostgreSQL enforces the deadline through V23. |
| Same verified capture already applied | Replay the recorded outcome. A subsequent cancellation can still refund the original capture through the cancellation event. |
| `PENDING_PAYMENT` at or after deadline | Expire and release the old claim under the gate if it is still pending. Record the capture as late and queue reconciliation and refund work. |
| `EXPIRED` or `CANCELLED` before application | Record the verified capture as unapplied. Queue reconciliation and refund work. The terminal booking and any replacement claim retain their state. |
| `CONFIRMED` or `COMPLETED` with a different valid capture | Mark the additional capture unapplied and queue refund work for that capture alone. |
| Wrong identity, amount, currency or an invalid persisted claim | Record the discrepancy. Keep inventory and funds decisions unchanged pending verified resolution. |

If the clock reaches the deadline between the application precheck and V23's transition check, roll back the attempted confirmation. Run the late-outcome decision again in a fresh gate transaction. If cancellation and application race, the gate decides the order. Cancellation after application produces a refund request for the applied capture. Cancellation first leaves any subsequently observed capture unapplied. A capture's provider timestamp does not extend the hold.

```mermaid
sequenceDiagram
    participant Provider
    participant Payment
    participant Booking
    participant DB as PostgreSQL
    Provider->>Payment: Signed event
    Payment->>DB: Commit inbox receipt and verification work
    Payment-->>Provider: Acknowledge
    Payment->>Provider: Fetch authoritative payment and order
    Payment->>DB: Commit verified capture and delivery event
    Payment->>Booking: Deliver verified capture
    Booking->>DB: Lock court and inspect booking and deadline
    alt Live hold and first matching capture
        Booking->>DB: Convert claim and commit confirmation
    else Expired or cancelled hold
        Booking->>DB: Persist late outcome and preserve replacement claim
        Booking-->>Payment: Reconcile unapplied capture
    else Duplicate capture
        Booking-->>Payment: Replay recorded outcome
    end
```

## Refund workflow and reconciliation

Booking's existing `REFUND_REQUIRED` event identifies a cancelled confirmed online booking. Payment resolves its exact applied capture and checks current provider facts before issuing work. An unapplied late or extra capture generates its own refund intent. A pending hold cancelled before any capture leaves a later capture to reconciliation. Walk-ins follow the venue's offline settlement policy.

Lock the capture to reserve the refundable amount and include confirmed refunds and unresolved refund intents in the budget. For a full refund, request the remaining verified refundable amount. If external activity or mismatched evidence makes the remaining amount uncertain, open a case. Persist the intent and dispatch work together. Track `PENDING`, `SUBMITTED`, `UNKNOWN`, `SUCCEEDED` and `FAILED` for the customer view. `UNKNOWN` identifies an ambiguous submission awaiting reconciliation. A provider acknowledgement can precede refund completion.

A worker calls the provider outside the transaction, then finalizes using its lease token. On ambiguous submission, query by reference or retry only with the same persisted identity and payload where the adapter guarantees safe replay. Confirm capture, amount and provider refund ID before finalizing. A provider's definitive rejection releases the reserved amount when no refund was applied. An ambiguous result retains its reservation until resolved. On Razorpay, use the documented idempotent refund operation where enabled for the account. [Razorpay refund creation](https://razorpay.com/docs/api/refunds/create-normal) · [Razorpay idempotent refund reference](https://hdfcbank-collectnow-docs.razorpay.com/api/refunds/normal-refunds-idempotent/)

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> SUBMITTED: Provider accepts refund
    PENDING --> UNKNOWN: Outcome ambiguous
    PENDING --> FAILED: Definitive rejection
    SUBMITTED --> SUCCEEDED: Provider verifies completion
    SUBMITTED --> FAILED: Provider verifies terminal failure
    UNKNOWN --> SUBMITTED: Resolve pending provider refund
    UNKNOWN --> SUCCEEDED: Resolve completed provider refund
    UNKNOWN --> FAILED: Resolve definitive failure
```

Reconciliation periodically scans unresolved orders, aged ready orders, unapplied captures and pending refunds. Use bounded batches, leases, capped backoff, and terminal escalation with audited replay. Compare provider observations to payments and refunds already persisted, then enqueue the same domain commands used for webhook processing. Escalate ambiguous or conflicting financial evidence with stable case IDs. Monitor inbox and outbox age, unknown submissions, late captures, stuck refunds, mismatches and retry exhaustion. Logs carry internal IDs and safe reason codes. Keep signed bodies, payment credentials, card data and customer contact fields out of logs and persisted business evidence.

## Failure cases and verification targets

| Scenario | Expected result |
| --- | --- |
| Order create succeeds remotely and response is lost | Stable operation reference converges on one order or a visible reconciliation case. No second chargeable order is created blindly. |
| Invalid signature, malformed payload or wrong environment | Reject before business writes. Test exact bytes, route binding and verification-key rotation. |
| Webhook commit fails or process crashes before acknowledgement | Provider retry can ingest it. After commit, repeated deliveries create one inbox record and converge on one capture. |
| Captured arrives before authorized, or a failed attempt precedes a successful retry | Authoritative facts allow valid capture. Older observations cannot downgrade verified funds. |
| Amount, currency, provider account or order mismatch | Record verifiable evidence and escalate. The booking stays unchanged. |
| Expiry, cancellation and confirmation race | Test independent PostgreSQL transactions, exact expiry equality and late capture after resale. Assert one active claim and a unique applied capture or refund outcome. |
| Duplicate capture from another provider payment ID | Preserve the original booking and route the extra capture into reconciliation. |
| Refund accepted remotely before timeout or crash | Reuse the original operation identity only where supported, and reconcile before any replacement attempt. Verify one refund across worker replays. |
| Parallel partial refunds or external provider refund | Reserved and completed amounts stay within verified captured funds. Reconcile external changes before further submission. |
| Outbox consumer restarts or loses its lease | Replay with the original event and operation IDs. An expired worker cannot finalize after a replacement worker claims the work. |

Provider tests should cover fixture-based adapter behavior and Razorpay Test Mode using configured account capabilities. Confirm lookup by merchant reference and refund idempotency before enabling automatic retries in production.


## Implemented persistence (PS-072)

V28 adds provider accounts, payment orders, payment attempts, normalized
payment events, and refunds. Provider IDs are unique within a merchant
account. Event receipts retain immutable reference fields and a SHA-256 digest.
Refunds reference a captured attempt in the same account and currency. The
database caps each refund at the capture amount. The refund use case owns the
cumulative budget and retries. See the [payment data dictionary](../database-erd.md).


## Razorpay sandbox order creation (PS-073)

Enable the sandbox API with `PLAYSLOT_RAZORPAY_ENABLED=true`. Supply
`PLAYSLOT_RAZORPAY_KEY_ID` and `PLAYSLOT_RAZORPAY_KEY_SECRET` to the backend
process from Test Mode. The adapter requires a Test Mode key, targets the
Razorpay Orders API, and returns only the public key ID to clients. Leave
sandbox mode disabled for ordinary local work without credentials.

With a customer access token and a payable booking, send
`POST /api/v1/bookings/{bookingId}/payment-orders` with an `Idempotency-Key`
header. The server uses the stored booking total in INR paise. The minimum is
100 paise. Follow the response's `Location` for the payment status.

The request that creates the durable intent makes the first provider call
outside the database transaction. Simultaneous requests and retries return
the existing intent for that booking. A successful provider response must
match the stored amount, currency, and receipt. Ambiguous outcomes are
recorded as `ORDER_UNKNOWN`. Recovery of interrupted `ORDER_PENDING` and
`ORDER_UNKNOWN` intents belongs to the reconciliation worker. The sandbox
slice returns a payment order while the booking remains pending payment.

[Razorpay Orders API](https://razorpay.com/docs/api/orders/create/)


## Customer sandbox checkout (PS-074)

The booking status page requests the existing payment order from PlaySlot
and loads Standard Checkout on demand. The modal uses the server-provided
Test Mode key ID, order ID, amount and currency. The UI disables checkout
when the booking hold is no longer payable.

A success callback changes the UI to awaiting server verification and
refreshes both payment and booking state. The payment endpoint alone can
report a verified capture. The booking endpoint alone can report reservation
confirmation. Closing the modal or receiving an attempt failure leaves
the customer's existing hold available for retry until its deadline.

The browser retains only the local payment ID and whether it is awaiting
verification in session storage scoped to the account and booking. Callback
fields are discarded. Server-side capture verification must be enabled before
a sandbox payment can progress from awaiting verification to captured in
PlaySlot.

[Razorpay Standard Checkout](https://razorpay.com/docs/payments/payment-gateway/web-integration/standard/integration-steps)


## Razorpay webhook ingress (PS-075)

Enable `PLAYSLOT_RAZORPAY_WEBHOOK_ENABLED` and configure
`PLAYSLOT_RAZORPAY_WEBHOOK_ACCOUNT_ID`, `PLAYSLOT_RAZORPAY_WEBHOOK_SECRET`,
and the same `PLAYSLOT_RAZORPAY_KEY_ID` used for sandbox orders. An optional
`PLAYSLOT_RAZORPAY_WEBHOOK_PREVIOUS_SECRET` supports deliveries signed before
a secret rotation. Remove it after the retry window.

The webhook endpoint accepts JSON bodies up to 256 KiB. It verifies the
signature over the original bytes before parsing and checks the signed
account ID. Supported events are recorded as `RECEIVED`, which serves as
the durable verification queue. Valid unsupported types are recorded as
`IGNORED`. The endpoint returns 204 after the receipt or duplicate decision
commits. An identical replay creates no new receipt. If the same event ID
carries a different signed body, V29 records the conflicting digest and
preserves the original receipt for investigation.

The inbox persists normalized object IDs and the SHA-256 digest. Provider
confirmation and booking transitions are separate processing steps, so
delivery order cannot change booking or payment state at ingress.

[Razorpay webhook signature and delivery guidance](https://razorpay.com/docs/webhooks/validate-test)


## Verified capture confirmation (PS-076)

The sandbox worker consumes due `payment.captured` and `order.paid`
receipts. It fetches payment facts directly from Razorpay, scoped to the
configured Test Mode account. For an order-only receipt, it checks the
payments for that order. Provider calls complete before database write locks
are acquired. A receipt without established capture evidence retries on a
30-second schedule and opens a review case on exhaustion.

The write transaction locks the physical court before payment rows. It
checks provider identity and expected amount, records the capture, and asks
Booking to apply it. Booking compares the capture against its immutable
total and verifies that the original claim is still live. A successful
transaction converts that claim, confirms the booking, records the applied
capture, and emits `BOOKING_CONFIRMED`. One booking can apply one capture.

If expiry wins, a capture is retained and a reconciliation case is opened.
An extra, mismatched or already-refunded capture also routes to review.
Review cases link to the original receipt and to a capture when available.
The worker does not issue refunds. If V23 detects expiry during the
confirmation statement, PostgreSQL rolls back the attempted confirmation
and the receipt remains eligible for a later pass.

When sandbox payments and webhook ingress are enabled, the worker runs every
five seconds by default. Set `PLAYSLOT_RAZORPAY_CAPTURE_DELAY_MS` to change the
delay or `PLAYSLOT_RAZORPAY_CAPTURE_SCHEDULING_ENABLED=false` to disable background
processing. [Razorpay payment lookup](https://razorpay.com/docs/api/payments/fetch-with-id/)

## Cancellation refunds (PS-077)

New reservations snapshot `PLAYSLOT_CANCELLATION_REFUND_BASIS_POINTS` (default
10000). Eligible customer cancellations refund that portion of the captured
amount, rounded down to whole paise. Venue cancellations refund the full
amount. Zero produces no provider request. Existing snapshots without the
field retain the full-refund default. The booking payment status endpoint
includes the refund amount and lifecycle state.

Payment consumes the cancellation outbox and records each receipt alongside
its refund intent. Pending and uncertain refunds reserve their share of the
verified capture. Before the first submission the worker checks the provider
balance. Amounts below the Razorpay minimum are recorded as failed.

The refund worker uses a database lease and a stable provider idempotency key
for each refund. A retry after an ambiguous response reuses the same key and
body. Once a provider refund ID is known, the worker polls its status.
`PENDING` is queued, `SUBMITTED` awaits provider completion, `SUCCEEDED` is
provider-confirmed, and `FAILED` records a terminal rejection or failure.
`UNKNOWN` records an uncertain result. After 12 dispatch attempts, unresolved
refunds remain available for reconciliation. The scheduler runs every ten
seconds by default when sandbox payments are enabled. Set
`PLAYSLOT_RAZORPAY_REFUND_SCHEDULING_ENABLED=false` to pause it.

[Razorpay normal refund API](https://razorpay.com/docs/api/refunds/create-normal)

## Payment reconciliation (PS-078)

With Razorpay enabled, the reconciliation worker runs every minute by
default. It checks up to 12 records per pass after 15 minutes without a local
update. It revisits unresolved orders, authorized attempts, pending refunds,
recent terminal attempts and refunds, and records with open findings. Recent
means updated within 24 hours. A ready order with no capture raises a pending
finding while the booking is pending. A recently expired booking can still
raise an alert if Razorpay shows a capture that PlaySlot missed.

The worker compares provider identity, amount, currency and state. It also
flags captures that failed to apply to a booking and differences between
the provider's refunded total and the sum of successful local refunds.
Missing provider references require review. A lookup failure leaves an
existing payment discrepancy open. This process reads provider state and
records findings. The capture and refund workers own payment and booking
transitions.

V32 stores the latest finding and timestamps for each checked record in
`payment.reconciliation_checks`. An open finding resolves after a
subsequent matching check. Each check uses a five-minute database claim
and rechecks after 15 minutes. The provider call runs outside the database
transaction on a dedicated scheduler.

Operators can call `GET /api/v1/admin/payments/reconciliation/alerts` for
open counts and oldest occurrence by subject and finding. Warning logs
carry the local record ID when a finding opens or changes. Micrometer
records `playslot.payment.reconciliation.alerts` for those transitions
and `playslot.payment.reconciliation.lookup.failures` for failed lookups.
This query lists the affected records in a read-only database session.

```sql
SELECT subject_type, subject_id, finding, local_status, provider_status,
       opened_at, checked_at
FROM payment.reconciliation_checks
WHERE finding IS NOT NULL AND resolved_at IS NULL
ORDER BY opened_at, subject_id;
```

Set `PLAYSLOT_RAZORPAY_RECONCILIATION_SCHEDULING_ENABLED=false` to pause
the worker or `PLAYSLOT_RAZORPAY_RECONCILIATION_DELAY_MS` to change the
interval. Alert routing to an external monitoring service requires a log
or metrics collector.

[Razorpay payment lookup](https://razorpay.com/docs/api/payments/fetch-with-id)
[Razorpay order payments](https://razorpay.com/docs/api/orders/fetch-payments)
[Razorpay refund lookup](https://hdfcbank-collectnow-docs.razorpay.com/api/refunds/fetch-specific-refund-payment/)

## Receipts and payment history (PS-079)

- `GET /api/v1/me/payments` lists payment orders for bookings owned by the
  authenticated customer.
- `GET /api/v1/admin/payments` lists orders across customers for platform
  administrators. Orders under reconciliation remain visible without a receipt.
- `GET /api/v1/bookings/{bookingId}/receipt` returns receipt data to the booking
  owner. It returns 404 when the booking is outside the caller's scope or
  has no applied verified capture.

History uses newest-first keyset pagination by order creation time and
local order ID. The cursor fixes the order creation cutoff for subsequent
pages and is scoped to the caller and endpoint. Status and refund totals
show the database state at the time of each request. Responses use
`Cache-Control: no-store`.

The receipt ID is the local attempt ID of the capture applied to the booking.
The captured amount and verification timestamp come from that attempt. The
issue timestamp comes from the booking's capture application. Confirmed,
completed and subsequently cancelled bookings retain the same receipt ID.
Successful refunds are summed in integer paise, and net paid is the capture
minus that sum. The API distinguishes the expected order amount from the
captured amount and never uses an unapplied capture to issue a receipt.

This JSON receipt records payment activity. Tax invoice issuance requires
separately approved requirements.

## Transactional business outbox (PS-085)

Booking holds and expiry, confirmation, cancellation and refund requests,
payment order outcomes, payment capture or failure, and terminal refund
outcomes enqueue within their source database transaction. V36 preserves
the UUIDs of existing booking outbox rows. Events carry the event UUID,
type, booking ID, local source record ID and event timestamp. Consumers
can load the current business state using those local references.

The scheduler claims up to 32 due rows with row locks and a one-minute
lease. The PostgreSQL publication feed and the acknowledgement commit
together. The feed is keyed by event UUID. The refund worker processes
published refund requests and retains its existing deduplication receipt.
A retry can reorder events, so consumers look up authoritative state
and handle duplicates using durable receipts.

Publication has eight attempts with exponential backoff. Terminal
failures remain stored and produce a warning with the event UUID and
a sanitized code. Administrators can inspect failure pages, pending
counts and oldest pending age at `GET /api/v1/admin/outbox`. Set
`PLAYSLOT_OUTBOX_SCHEDULING_ENABLED=false` to pause publication while
business transactions continue to enqueue. Refund requests resume
processing after publication resumes.
