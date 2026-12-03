# PS-017 — PostgreSQL entity relationship design

**Status** Proposed physical schema for review. This is a design document. Flyway migrations and JPA mappings will implement the approved schema in later work.

The schema follows the [architecture guide](README.md), the [low-level design](lld/README.md), and the ADRs for [court inventory](adr/0002-postgresql-court-inventory.md) and [payment reconciliation](adr/0003-payment-reconciliation-and-outbox.md). PostgreSQL 17 with PostGIS is the local verification target. Module schemas show write ownership. Redis can cache derived data. It has no authority over reservations, payments, or refunds.

## Mermaid ERD

```mermaid
erDiagram
    direction LR

    USERS ||--o{ USER_ROLES : holds
    ROLES ||--o{ USER_ROLES : grants
    USERS ||--o{ VENUE_MEMBERSHIPS : joins
    VENUES ||--o{ VENUE_MEMBERSHIPS : scopes
    VENUES ||--o{ VENUE_SPORTS : configures
    SPORTS ||--o{ VENUE_SPORTS : classifies
    VENUES ||--o{ VENUE_AMENITIES : offers
    AMENITIES ||--o{ VENUE_AMENITIES : classifies
    VENUES ||--o{ VENUE_MEDIA : owns
    VENUES ||--o{ VENUE_APPROVAL_DECISIONS : receives
    VENUES ||--o{ COURTS : contains
    VENUES ||--o{ VENUE_SCHEDULES : versions
    VENUE_SCHEDULES ||--o{ SCHEDULE_WINDOWS : defines
    COURTS ||--o{ COURT_SPORTS : supports
    SPORTS ||--o{ COURT_SPORTS : enables
    COURTS ||--o{ SLOTS : offers
    VENUE_SCHEDULES ||--o{ SLOTS : generates
    SLOTS ||--o{ SLOT_SPORTS : offers
    COURT_SPORTS ||--o{ SLOT_SPORTS : permits
    COURTS ||--|| COURT_GATES : guards
    COURT_GATES ||--o{ COURT_CLAIMS : serializes
    USERS ||--o{ BOOKING_QUOTES : requests
    COURT_SPORTS ||--o{ BOOKING_QUOTES : prices
    BOOKING_QUOTES ||--|{ QUOTE_SLOTS : selects
    SLOTS ||--o{ QUOTE_SLOTS : selected_by
    BOOKING_QUOTES o|--o| BOOKINGS : redeemed_once
    USERS o|--o{ BOOKINGS : owns
    COURT_SPORTS ||--o{ BOOKINGS : reserves_for
    BOOKINGS ||--|{ BOOKING_SLOTS : includes
    SLOTS ||--o{ BOOKING_SLOTS : reserved_in
    BOOKINGS o|--|| COURT_CLAIMS : occupies
    BOOKINGS ||--o| PAYMENT_ORDERS : requests
    PROVIDER_ACCOUNTS ||--o{ PAYMENT_ORDERS : processes
    PROVIDER_ACCOUNTS ||--o{ WEBHOOK_RECEIPTS : receives
    PAYMENT_ORDERS ||--o{ PAYMENT_ATTEMPTS : records
    PAYMENT_ATTEMPTS ||--o{ REFUNDS : returns

    USERS {
        uuid id PK
        text email_normalized UK
        text status
    }
    ROLES {
        text code PK
    }
    USER_ROLES {
        uuid user_id PK,FK
        text role_code PK,FK
    }
    VENUE_MEMBERSHIPS {
        uuid venue_id PK,FK
        uuid user_id PK,FK
        text venue_role
    }
    VENUES {
        uuid id PK
        text time_zone
        geography location
        text publication_state
        text approval_state
        bigint version
    }
    AMENITIES {
        text code PK
        boolean active
    }
    VENUE_AMENITIES {
        uuid venue_id PK,FK
        text amenity_code PK,FK
    }
    VENUE_SPORTS {
        uuid venue_id PK,FK
        uuid sport_id PK,FK
    }
    VENUE_MEDIA {
        uuid id PK
        uuid venue_id FK
        text storage_key
        text status
        int position
    }
    VENUE_APPROVAL_DECISIONS {
        uuid id PK
        uuid venue_id FK
        uuid actor_user_id FK
        bigint reviewed_version
        text action
    }
    COURTS {
        uuid id PK
        uuid venue_id FK
        text status
    }
    SPORTS {
        uuid id PK
        text code UK
    }
    COURT_SPORTS {
        uuid court_id PK,FK
        uuid sport_id PK,FK
    }
    VENUE_SCHEDULES {
        uuid id PK
        uuid venue_id FK
        date effective_from
    }
    SCHEDULE_WINDOWS {
        uuid id PK
        uuid schedule_id FK
        smallint iso_weekday
    }
    SLOTS {
        uuid id PK
        uuid court_id FK
        uuid schedule_id FK
        timestamptz starts_at
        timestamptz ends_at
    }
    SLOT_SPORTS {
        uuid slot_id PK,FK
        uuid sport_id PK,FK
        uuid court_id FK
    }
    COURT_GATES {
        uuid court_id PK,FK
        boolean accepts_claims
    }
    COURT_CLAIMS {
        uuid id PK
        uuid court_id FK
        uuid booking_id FK,UK
        tstzrange occupied_during
        timestamptz released_at
    }
    BOOKING_QUOTES {
        uuid id PK
        uuid customer_user_id FK
        uuid court_id FK
        uuid sport_id FK
    }
    QUOTE_SLOTS {
        uuid quote_id PK,FK
        uuid slot_id PK,FK
    }
    BOOKINGS {
        uuid id PK
        uuid customer_user_id FK
        uuid court_id FK
        uuid sport_id FK
        uuid quote_id FK,UK
        text status
    }
    BOOKING_SLOTS {
        uuid booking_id PK,FK
        uuid slot_id PK,FK
        uuid court_id FK
    }
    PROVIDER_ACCOUNTS {
        uuid id PK
        text provider_code
    }
    PAYMENT_ORDERS {
        uuid id PK
        uuid booking_id FK,UK
        uuid provider_account_id FK
        bigint amount_paise
    }
    PAYMENT_ATTEMPTS {
        uuid id PK
        uuid order_id FK
        text provider_payment_id
        bigint captured_paise
    }
    REFUNDS {
        uuid id PK
        uuid payment_attempt_id FK
        bigint amount_paise
        text status
    }
    WEBHOOK_RECEIPTS {
        uuid provider_account_id PK,FK
        text provider_event_id PK
    }
```

The booking-to-claim line models one claim for each booking and an optional booking for each claim. The optional side represents maintenance. Required child rows for quotes and bookings are written with their parent in one transaction. Foreign keys alone cannot require a parent to have a child. The ERD omits generic idempotency, outbox, and consumption records. Their shapes are defined below.

## Data dictionary

### Conventions

- Names use `schema.table`. `PK` is the primary key, `FK` is a foreign key, and `UQ` is a unique constraint. Columns are `NOT NULL` unless marked nullable. Entity IDs are UUIDs allocated by the owning module. Status codes are text constrained to the documented sets.
- Mutable tables carry `created_at timestamptz DEFAULT CURRENT_TIMESTAMP` and `updated_at timestamptz DEFAULT CURRENT_TIMESTAMP`. The owning writer sets `updated_at` in the same transaction as an update. Immutable rows marked **append-only** carry `created_at` only. Catalog rows updated using the LLD's optimistic-version check also carry `version bigint DEFAULT 0 CHECK (version >= 0)`.
- User-initiated privileged writes carry the actor ID on the operation or in the owning module's audit event. Automated events record the operation or causation ID. Audit records capture actor, action, target, timestamp, and correlation ID without passwords, tokens, raw provider bodies, or unnecessary contact details. Retention and erasure policy require approval.
- Store instant timestamps as `timestamptz` and present them using the venue's IANA zone. Configure UTC for database sessions and serialize API instants with `Z`. A schedule's weekday and minutes are local wall-clock values. Money is `bigint` paise. Booking and quote totals are between 0 and 9,007,199,254,740,991 paise to preserve exact JavaScript REST values. Apply the same upper bound and require positive order, verified capture, and refund amounts. Currency is INR for this slice.
- Use `NO ACTION` for business and historical FKs. Lifecycle statuses, revocation timestamps, and separately reviewed retention operations preserve historical references. FK checks enforce references. Module ports and scoped authorization enforce which actor may access them.

### Identity and venue access

| Table | Columns beyond common audit fields | Keys and checks |
|---|---|---|
| `identity.users` | `id uuid`, `email_normalized text`, `password_hash text`, `status text` | PK `id`. UQ normalized email. Identity applies one canonical email normalization policy on all writes. Status in `ACTIVE, DISABLED`. Store only the password hash. |
| `identity.roles` | `code text`, `display_name text` | PK `code`. Platform roles `CUSTOMER, PARTNER, ADMIN` are seeded reference data. |
| `identity.user_roles` | `user_id uuid`, `role_code text`, `granted_by uuid nullable`, `revoked_at timestamptz nullable` | PK `(user_id, role_code)`. FKs to users, roles, and the granting user where present. Active grants have no revocation timestamp. Record grant and revoke history through audit events. |
| `venue.venue_memberships` | `venue_id uuid`, `user_id uuid`, `venue_role text`, `granted_by uuid nullable`, `revoked_at timestamptz nullable` | PK `(venue_id, user_id)`. FKs to the catalog venue and identity users. Venue role in `OWNER, MANAGER, OPERATOR`. One effective venue role per account per venue in this draft. |

### Catalog, schedules, and sessions

| Table | Columns beyond common audit fields | Keys and checks |
|---|---|---|
| `catalog.venues` | `id uuid`, `name text`, address lines, locality, region, postal code, country code, `location geography(Point,4326)`, `time_zone text`, `publication_state text`, `approval_state text`, `submitted_version bigint nullable`, `version bigint` | PK `id`. Validate coordinates and IANA zone. Publication in `DRAFT, PUBLISHED, WITHDRAWN`. Require approved state for published records. See the [venue LLD](lld/venue.md) for approval transitions. |
| `catalog.venue_sports` | `venue_id uuid`, `sport_id uuid`, `created_at timestamptz` | Composite PK and FKs to venues and sports. Reverse index supports sport-to-venue lookups. Court-level eligibility continues to use `court_sports`. |
| `catalog.amenities` and `catalog.venue_amenities` | Amenity code and active flag, with venue ID and amenity code in the join | PK amenity code and composite join PK. Join FKs to venue and amenity. New associations require an active code. |
| `catalog.venue_media` | `id uuid`, `venue_id uuid`, `storage_key text`, `status text`, `alt_text text`, `position integer nullable` | PK media ID, FK venue, UQ storage key and venue/position for attached media. Position is nonnegative when present. Only ready records may have a position. |
| `administration.venue_approval_decisions` | `id uuid`, `venue_id uuid`, `actor_user_id uuid`, `reviewed_version bigint`, `action text`, `reason_code text` | Append-only. PK decision ID, FKs to venue and actor. UQ venue and reviewed version. Decision and Catalog state commit together. |
| `catalog.courts` | `id uuid`, `venue_id uuid`, `name text`, `status text`, `version bigint`, `resource_type text`, nullable `surface text`, `capacity integer`, `indoor boolean` | PK `id`. FK venue. Require nonblank name. Status in `ACTIVE, INACTIVE, RETIRED`. Resource type is `COURT` or `TURF`. Physical resource IDs stay stable across sport changes. |
| `catalog.sports` | `id uuid`, `code varchar(40)`, `name varchar(100)`, `enabled boolean` | PK `id`, UQ immutable lowercase code. V6 introduces and seeds the catalog. Administrators can rename, disable, and restore entries through the sports API. Disable preserves IDs for historical references. |
| `catalog.court_sports` | `court_id uuid`, `sport_id uuid`, `enabled boolean` | PK `(court_id, sport_id)`. FKs to courts and sports. Deactivation retains the row and history. An FK proves association. The owning transaction checks current eligibility. |
| `catalog.venue_schedules` | `id uuid`, `venue_id uuid`, `revision bigint`, `effective_from date`, `time_zone text` | Append-only. PK `id`. FK venue. UQ `(venue_id, revision)` and `(venue_id, effective_from)`. Positive revision. Select the most recent effective revision on or before the local date. Freeze the zone used by the revision. |
| `catalog.schedule_windows` | `schedule_id uuid`, `iso_weekday smallint`, `opens_minute smallint`, `closes_minute smallint` | Append-only. FK schedule. Weekday 1–7. Require `0 <= opens_minute < closes_minute <= 1440`. Split overnight windows at midnight. GiST exclusion prevents overlaps and duplicates for a schedule and weekday. |
| `catalog.venue_date_exceptions` and `catalog.venue_exception_windows` | Venue, local date, closed flag and replacement intervals | One exception per venue/date. Windows reference the exception and have a GiST exclusion constraint for same-date overlap. |
| `catalog.venue_closures` | ID, venue, optional court, UTC start and end, reason and cancellation timestamp | Composite court foreign key enforces venue scope. GiST exclusions reject overlapping non-cancelled intervals within the same venue-wide or court scope. |
| `availability.slots` | `id uuid`, `court_id uuid`, `starts_at timestamptz`, `ends_at timestamptz`, `status varchar`, `price_paise bigint nullable`, `withdrawn_at timestamptz nullable` | Flyway V16 creates the table with a court FK, PK `id`, and UQ `(court_id, starts_at, ends_at)` and `(id, court_id)`. The interval must be finite and increasing. The GiST exclusion constraint rejects overlapping `ACTIVE` intervals for one court. `WITHDRAWN` rows preserve historical identities. Scheduling provenance is added with generation. |
| `availability.slot_sports` | `slot_id uuid`, `court_id uuid`, `sport_id uuid`, `withdrawn_at timestamptz nullable` | PK `(slot_id, sport_id)`. Composite FK `(slot_id, court_id)` to slots and `(court_id, sport_id)` to court sports. Retain withdrawn offerings for history. Eligibility checks the current offering and catalog state. Sport is independent of the physical slot identity. |

### Quotes, bookings, and physical inventory

| Table | Columns beyond common audit fields | Keys and checks |
|---|---|---|
| `pricing.booking_quotes` | `id uuid`, `customer_user_id uuid`, `court_id uuid`, `sport_id uuid`, `total_paise bigint`, `expires_at timestamptz` | Append-only. PK `id`. FK customer and composite FK to court sports. UQ `(id, court_id)` for selection integrity. Require `expires_at > created_at`. Immutable price and selection. |
| `pricing.quote_slots` | `quote_id uuid`, `slot_id uuid`, `court_id uuid` | Append-only. PK `(quote_id, slot_id)`. Composite FKs `(quote_id, court_id)` and `(slot_id, court_id)` prevent selecting another court. The quote writer checks the sport and contiguity. |
| `booking.bookings` | `id uuid`, `court_id uuid`, `sport_id uuid`, `customer_user_id uuid nullable`, `created_by uuid`, `quote_id uuid nullable`, `channel text`, `status text`, `hold_expires_at timestamptz nullable`, `total_paise bigint`, `cancellation_policy_snapshot jsonb`, `cancelled_at timestamptz nullable`, `cancelled_by uuid nullable`, `cancellation_reason text nullable` | PK `id`, UQ `(id, court_id)`, UQ `quote_id`. FKs to court sports, users, and `(quote_id, court_id)` to quote. Verify customer, sport, selection, amount, and quote expiry in the hold transaction. `CUSTOMER` requires a customer, quote, and future-at-creation hold expiry. `WALK_IN` omits quote and expiry. Status in `PENDING_PAYMENT, CONFIRMED, EXPIRED, CANCELLED, COMPLETED`. Pending and expired states are customer-only. Require cancellation timestamp, actor, and reason together only in `CANCELLED`. Snapshot historical terms as a versioned JSON object. |
| `booking.booking_slots` | `booking_id uuid`, `slot_id uuid`, `court_id uuid` | Append-only. PK `(booking_id, slot_id)`. Composite FKs `(booking_id, court_id)` and `(slot_id, court_id)` prevent cross-court attachment. Sort joined slots by start time. The transaction verifies they are consecutive, eligible for the selected sport, and cover the claim interval. |
| `booking.court_gates` | `court_id uuid`, `accepts_claims boolean` | PK and FK court. Create with the court and close with retirement. Acquire `FOR UPDATE` before any inventory-affecting write. |
| `booking.court_claims` | `id uuid`, `court_id uuid`, `booking_id uuid nullable`, `kind text`, `starts_at timestamptz`, `ends_at timestamptz`, `occupied_during tstzrange GENERATED ALWAYS AS (tstzrange(starts_at, ends_at, '[)')) STORED`, `created_by uuid`, `released_at timestamptz nullable` | PK `id`. FK court gate. UQ `booking_id` and composite FK `(booking_id, court_id)` to bookings. FK actor. `BOOKING` requires `booking_id`; `MAINTENANCE` requires null. Require finite increasing times. `released_at`, when set, is at or after creation. One booking claim covers the full consecutive selection. The partial exclusion constraint applies to every active booking, walk-in, and maintenance interval. |

History and associations are normalized by owner. The copied `court_id` in association rows provides composite FK enforcement. The generated range and recorded booking amount preserve, respectively, an indexed representation and the agreed commercial snapshot. Booking start and end times are read from its claim.

### Payments, refunds, and provider delivery

| Table | Columns beyond common audit fields | Keys and checks |
|---|---|---|
| `payment.provider_accounts` | `id uuid`, `provider_code text`, `merchant_reference text`, `enabled boolean` | PK `id`. UQ `(provider_code, merchant_reference)`. Provider code `RAZORPAY` for this slice. Provider secrets remain in runtime secret configuration. |
| `payment.payment_orders` | `id uuid`, `booking_id uuid`, `provider_account_id uuid`, `order_operation_id uuid`, `provider_order_id text nullable`, `amount_paise bigint`, `currency text`, `status text` | PK `id`. FK booking and provider account. UQ booking and operation ID. UQ `(provider_account_id, provider_order_id)` for known references. UQ `(id, provider_account_id)` for attempt integrity. Currency `INR`. Status in `ORDER_PENDING, ORDER_READY, ORDER_UNKNOWN, CAPTURED, FAILED`. Ready or captured requires a provider order ID. |
| `payment.payment_attempts` | `id uuid`, `order_id uuid`, `provider_account_id uuid`, `provider_payment_id text`, `status text`, `captured_paise bigint nullable`, `verified_at timestamptz nullable` | PK `id`. Composite FK `(order_id, provider_account_id)` to its order. UQ `(provider_account_id, provider_payment_id)` and `(id, provider_account_id)`. Status in `AUTHORIZED, CAPTURED, FAILED`. A captured attempt requires positive verified amount and verification timestamp. Retain multiple distinct captures for reconciliation. Booking applies at most one while its hold qualifies. |
| `payment.refunds` | `id uuid`, `payment_attempt_id uuid`, `provider_account_id uuid`, `operation_id uuid`, `provider_refund_id text nullable`, `reason_code text`, `amount_paise bigint`, `status text`, `verified_at timestamptz nullable` | PK `id`. Composite FK `(payment_attempt_id, provider_account_id)` to its attempt. UQ operation ID and `(provider_account_id, provider_refund_id)` when known. Status in `PENDING, SUBMITTED, UNKNOWN, SUCCEEDED, FAILED`. A successful refund requires provider reference and verified timestamp. Currency is inherited from the captured payment. |
| `payment.webhook_receipts` | `provider_account_id uuid`, `provider_event_id text`, `event_type text`, `body_sha256 bytea`, `received_at timestamptz`, `status text`, `failure_code text nullable` | PK `(provider_account_id, provider_event_id)`. FK provider account. Check digest length 32 bytes. Status in `RECEIVED, VERIFIED, IGNORED, REJECTED`. Store digest, provider references as needed in restricted verification work, and a redacted result. Deduplicate and acknowledge after committing the receipt and durable work. |

Reusable coordination tables live in each owning module when needed. The request-key table uses PK `(principal_id, operation, idempotency_key)`, a request digest, HTTP outcome and resource reference, creation and expiry. Persist the result with the originating mutation. Each outbox row has an `event_id` PK, event type and version, aggregate ID, bounded payload, creation and availability timestamps, attempt count, lease token and lease expiry, and processed timestamp. Deduplicate consumers with PK `(consumer, event_id)`. Do not couple consumer retention to outbox retention with a foreign key.

## Inventory constraint and transaction boundaries

Enable `postgis` and `btree_gist` before creating dependent types or GiST indexes. Use the following constraint on the generated column above. Equality uses the UUID operator class from `btree_gist`. Range overlap uses `tstzrange &&`. The predicate depends on stored state. [PostgreSQL range constraints](https://www.postgresql.org/docs/17/rangetypes.html#RANGETYPES-CONSTRAINT) · [btree_gist](https://www.postgresql.org/docs/17/btree-gist.html)

```sql
ALTER TABLE booking.court_claims
    ADD CONSTRAINT court_claims_no_active_overlap
    EXCLUDE USING gist (
        court_id WITH =,
        occupied_during WITH &&
    ) WHERE (released_at IS NULL);
```

1. **Create hold, walk-in, or maintenance.** Lock the court gate and check it is open. Capture database time after lock acquisition. Transition expired holds and release their claims under the same gate before inserting the replacement claim. Recheck the current court, sport and slots, validate the quote if present, and commit booking, selected slots, claim, retry record, and event together. A conflicting insert raises SQLSTATE `23P01` and maps to `SLOT_UNAVAILABLE`. A transaction that fails creates no partial selection.
2. **Confirm, expire, cancel, or retire.** Use the same gate, then lock booking and claim rows. Multiple gates are locked in stable court-ID order when needed. Apply compare-and-transition rules before writing. Cancellation or expiry releases the claim in the same commit. Court retirement closes its gate and updates the catalog record only when no future or in-progress claim remains. Active claims for completed sessions may be released after their end. Disallow backdated claims.
3. **Record provider evidence.** Verify signature before recording a receipt. Store the receipt and verification work in one transaction. Perform provider calls outside database locks. A verified capture updates the payment state with its outbox event. Booking consumes the event in a separate, idempotent transaction. A capture that cannot confirm an active hold stays available for refund reconciliation and preserves any replacement claim.
4. **Reserve refund capacity.** Lock the captured payment attempt. Sum pending, submitted, unknown, and successful reservations against its verified amount. Insert the refund operation only if the total remains within that amount. Every writer uses the same attempt lock. A terminal verified failure releases capacity. A row-level `CHECK` handles amount validity. The cross-row total requires the transaction and lock. Unknown provider outcomes are reconciled under the existing operation ID before retry.

## Index plan

Primary keys, unique constraints, and exclusions already create indexes. Add the following supporting indexes for concrete access paths. Review redundant FK indexes against actual plans and cardinalities.

| Query or operation | Index |
|---|---|
| Active venue membership and reverse role lookup | `venue_memberships (user_id, venue_id) WHERE revoked_at IS NULL` and `user_roles (role_code, user_id) WHERE revoked_at IS NULL`. Membership by venue and user uses the PK. |
| Nearby published venues | GiST on `venues(location) WHERE publication_state = 'PUBLISHED' AND approval_state = 'APPROVED'`. Filter with `ST_DWithin` and order by computed distance plus venue ID. Query predicates must match the partial index. [PostGIS ST_DWithin](https://postgis.net/docs/ST_DWithin.html) |
| List venue courts and resolve sports filter | `courts (venue_id, status, id)`, `court_sports (sport_id, court_id) WHERE enabled`. |
| Select schedule and expand court sessions | Schedule UQ `(venue_id, effective_from)` supports a backward revision lookup. Slot UQ `(court_id, starts_at, ends_at)` supports chronological court-window reads. |
| Lookup availability conflicts and retirement candidates | The active-claim GiST exclusion index supports court and interval overlap. Add `court_claims (court_id, ends_at) WHERE released_at IS NULL` for future or in-progress claims if measured plans justify it. |
| Booking history and slot reverse lookup | `bookings (customer_user_id, created_at DESC, id DESC)` for customer pagination and `booking_slots (slot_id, booking_id)` for historical references. |
| Find expired holds | `bookings (hold_expires_at, id) WHERE status = 'PENDING_PAYMENT'`. Compare to a bound cutoff in queries. Keep time functions out of the index predicate. |
| Provider retry and refund balance | Provider identities use UQ indexes. Add `payment_attempts (order_id)`, `refunds (payment_attempt_id, status)`, and workflow-specific pending-work indexes as measured. |
| Lease available outbox work | `outbox_events (available_at, event_id) WHERE processed_at IS NULL` per producer, with lease time checked during the claim query. |

## Implementation and verification plan

Apply Flyway changes in dependency order. Create extensions and namespaces first, then identity and catalog, membership and schedules, slots and quotes, bookings and claims, and finally payment tables and supporting work indexes. Apply and validate the schema against a fresh database and an upgrade from the preceding version when one exists. Verify booking contention with independent transactions, schedule windows with adjacent and overlapping fixtures, composite FKs for mismatched courts, and refund capacity under concurrent requests. Capture `EXPLAIN (ANALYZE, BUFFERS)` for representative PostGIS radius, slot interval, and expiry queries before treating the proposed indexes as production sizing decisions.

Approval is still needed for the hold duration, policy snapshot shape, effective-date and DST rules, provider retention, and zero-price booking behavior. Refresh sessions, partner approval workflow details, settlement, reviews, and notification persistence are outside this ERD.

### PS-017 verification results

Mermaid parsed the ERD and every one of its 23 entities has a dictionary entry. A disposable PostgreSQL 17.5 and PostGIS 3.5.2 instance accepted adjacent claims and separate courts, rejected overlapping walk-ins and maintenance, rejected mismatched court references and overlapping schedule windows, and allowed a new claim after release. A concurrent writer waited for the competing uncommitted claim. Retrying after commit returned exclusion violation `23P01`.

On synthetic data with 14,400 bulk court claims and 20,001 venues, the overlap and radius queries selected their respective GiST indexes. This verifies those access paths on the fixture. Full migration, application transaction, refund concurrency, and production performance checks remain pending. The existing Maven `clean verify` suite passed all 11 tests.
