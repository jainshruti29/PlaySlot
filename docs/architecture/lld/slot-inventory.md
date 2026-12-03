# PS-051 — Slot inventory low-level design

**Status** Approved. [ADR 0005](../adr/0005-fixed-duration-slot-grid.md) records the MVP grid decision. [ADR 0002](../adr/0002-postgresql-court-inventory.md) remains the authority for write concurrency. This design extends the [venue calendar](venue.md) and [slot and booking contracts](README.md).

## Ownership and contracts

| Owner | Responsibility | Proposed port |
| --- | --- | --- |
| Catalog | Venue timezone, calendar revisions, exceptions, operational closures, physical courts, eligible sports | `CalendarReader.resolve(courtId, localDate)` returns timezone, resolved windows, closures, court and sport eligibility, and a source revision stamp |
| Availability | Effective court grid configuration, generation, historical slot IDs and sport offerings, advisory read model | `SlotInventory.readWindow(courtId, from, to, sportId)` and `recheckSelection(courtId, sportId, slotIds, now)` |
| Pricing | Effective rules, exact paise arithmetic, immutable customer quotes and search offer facts | `QuoteReader.get(quoteId, customerId)` and `PriceRules.priceSelection(court, sport, slots)` |
| Booking | Physical court gate, active interval claims, hold expiry, walk-ins, maintenance and release | `CourtInventoryGates` and `ActiveClaims.overlapping(courtId, interval, asOf)` |
| Search | Reads indicative offer facts and rechecks current Catalog visibility | Existing Search-owned 60-minute offer projection |

```mermaid
flowchart LR
    Client --> Availability
    Availability --> Calendar["Catalog calendar and court eligibility"]
    Availability --> Grid["Availability grid and slot projection"]
    Availability --> Claims["Booking claim query"]
    Quote["Pricing quote"] --> Availability
    Quote --> Rules["Pricing rules"]
    Booking["Booking commands"] --> Availability
    Booking --> Quote
    Booking --> Gate["PostgreSQL court gate and interval exclusion"]
    Rules --> Search["Search offer projection"]
```

## MVP grid and generation

- Configure one duration per physical court and effective venue-local date. The initial duration is **60 minutes**, with **15, 30, or 60** minute choices. Apply changes from a future local date. Assign a monotonically increasing grid revision. Sports on the same court share that grid.
- For local date `D`, use the first valid instant of `D` and the first valid instant of `D + 1` in the venue's IANA timezone. Anchor the grid at the first instant of the day and advance by the configured number of **elapsed UTC minutes**. Drop a trailing fragment shorter than one slot. A skipped civil date yields zero slots. A slot may end exactly at the next local day boundary. Consecutive slots can span midnight if their UTC boundaries touch.
- Read the latest Catalog weekly revision effective on `D`. Apply the date exception in place of the entire day's weekly windows, including overnight spillover. Build the union of eligible UTC segments by partitioning the day at timezone transitions and at every valid instant for an opening or closing wall-clock boundary. For each segment, project its start to local minutes and apply the half-open opening predicate. Merge adjacent open segments. Emit only full grid cells contained in the resulting union.
- This conversion produces distinct UTC slots for repeated wall times and no slots for nonexistent local times. For example, an always-open 60-minute court yields 23 slots on a typical spring-forward day and 25 on a fall-back day. During a 30-minute offset transition, labels can shift by 30 minutes relative to the local clock. Show the UTC offset with repeated local labels. A window from 09:10 to 11:20 on an ordinary 30-minute grid yields slots starting at 09:30, 10:00, and 10:30.
- A generated slot is keyed by `(court_id, starts_at, ends_at)` and keeps a stable UUID across retries, withdrawal, and reinstatement of the identical interval. A duration change creates new identities only where bounds differ. Keep historic rows and associations. Reconcile sports separately, retaining withdrawn associations. A slot with no eligible sport cannot be selected.
- Materialize a rolling 31 venue-local day horizon including today. Refresh on horizon advance and on calendar, grid, and eligibility changes. Use a deterministic per-court/date upsert with source stamps covering weekly revision, exception version, and grid revision. Compute outside the lock if needed, then re-read stamps under the court gate before any upsert or withdrawal. Retry stale work and rebuild missing days. Closure release changes effective availability without requiring a new slot ID.
- Use bounded per-court/day generation transactions. Persist slot or sport changes and any projection-repair events together. A failed generation keeps the previously committed projection. The public read suppresses stale cells using authoritative eligibility and revisions, or returns `503` when it cannot verify the window.

## Effective slot state

Store the schedule projection independently of claim states. Derive the internal effective state at a single UTC `asOf` for each interval. Evaluate in the order shown.

| State | Condition | Transition trigger |
| --- | --- | --- |
| `WITHDRAWN` | Slot or selected sport is no longer generated or eligible | Schedule, grid, court or sport edit |
| `PAST` | Start is at or before `asOf` | Clock advances |
| `BLOCKED` | Active operational closure or maintenance interval overlaps the slot | Closure or maintenance added or removed |
| `BOOKED` | A confirmed Booking or walk-in interval overlaps | Confirmation, cancellation, or walk-in |
| `HELD` | A pending customer claim overlaps and hold expiry is strictly after `asOf` | Hold creation, expiry, or cancellation |
| `AVAILABLE` | None of the above | Release, expiry, reopened calendar, or generation |

A closure that overlaps even part of a slot blocks the entire cell. The overlap rule is `a.start < b.end && b.start < a.end`, so adjacency stays eligible. At the exact hold deadline a hold is expired. The read can show availability after deadline before cleanup commits. A writer must retire the old claim under the gate before it can reuse the interval. Effective states are advisory and contain no booking or claimant details.

Public `GET /api/v1/courts/{courtId}/slots` exposes the existing `available` boolean, UTC bounds, supported sport IDs and response `asOf`, with the venue timezone for display. A published eligible court can return an empty window. A hidden or inactive court returns `404`; inverted or over-31-day UTC windows return `422`; missing or malformed parameters return `400`. Return current generated sessions fully contained in `[from,to)`, ordered by start then ID. A future request beyond the generation horizon returns only generated sessions. Availability describes the physical inventory. Quote generation checks pricing independently.

PS-055 adds venue-local date queries at `GET /api/v1/venues/{venueId}/availability` and at the court slot route. The venue route accepts optional court and sport filters. Both use one repeatable-read snapshot, keep only future active slots that still match the calendar and grid, and exclude cells overlapping closures, active holds, bookings or maintenance. Each result includes elapsed duration, `AVAILABLE` status and indicative INR paise, or null when pricing is unavailable. With no sport filter, the price is the lowest configured rate among eligible sports. The results remain advisory.

V19 creates the Booking-owned physical claim table and the overlap constraint. The read adapter ignores expired holds and released claims. Booking commands that create, confirm or release claims remain subsequent work. Availability responses and tests use persisted claims directly.

### Redis strategy

PS-058 caches active slot identities and UTC bounds for recurring court/day views. These inputs are shared by every sport filter on that court/date. The cache can avoid fetching an entire day's slot rows on a hit. Arbitrary UTC windows, holds, bookings, maintenance, publication, calendar eligibility, and prices continue to read PostgreSQL. There is no claimed production latency improvement. The cache is opt-in until hit rates and end-to-end latency justify enabling it for a workload.

Set `PLAYSLOT_SLOT_CACHE_ENABLED=true` to enable it. The key includes the court ID, UTC day bounds and a PostgreSQL version token. Flyway V21 refreshes the token in the same transaction as slot inserts, updates and deletes. Old keys become unreachable after commit and expire within the configured TTL. Booking claims and calendar edits are read live, including when the slot list is served from Redis. No booking write uses Redis, and the PostgreSQL exclusion constraint remains the final overlap guard.

The default TTL is 10 seconds and `PLAYSLOT_SLOT_CACHE_TTL_SECONDS` accepts 1–30. Configure `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, and `PLAYSLOT_SLOT_CACHE_TLS` as appropriate. The connect and socket timeout defaults to 100 ms and can be set with `PLAYSLOT_SLOT_CACHE_TIMEOUT_MS` from 1 to 2,000. Redis failures fall back to PostgreSQL and briefly bypass Redis. The `playslot.slots.cache.reads` metric reports hit, miss, bypass, invalid and unavailable outcomes.

## Schedules, closures, and atomic writes

| Command | Boundary and failure outcome |
| --- | --- |
| Edit weekly hours, exception, grid or court-sport eligibility | Keep venue-wide commands serialized on the Catalog venue row, then lock the affected Booking gates in court UUID order. Re-evaluate currently held and confirmed intervals after retiring expired claims. Reject an edit that would invalidate their eligibility or slot IDs. Write the effective change and regeneration work in one commit. Existing bookings keep their historical slots. |
| Add or cancel a Catalog operational closure | Use the existing venue or court scope, and lock affected Booking gates. Reject a new closure overlapping any active hold or confirmed booking, without silently cancelling it. Preserve source closure records and their existing same-scope restrictions. Booking reconciles **disjoint** maintenance coverage per court from active closure and direct maintenance intervals under those same gates. Changes to source metadata, claim coverage, audit, and outbox commit atomically. |
| Add direct court maintenance | Authorize venue membership, lock the court gate, retire expired holds, and reject an overlap with an active customer or walk-in claim or another direct block on the same court. Feed the interval into the same Booking maintenance coverage transaction. Record its source identity and idempotency result. Existing venue-wide and court-specific closures can intersect. Recompute coverage on removal so any remaining source still blocks its range. |
| Quote consecutive slots | Read eligible cells and pricing rules in a consistent read snapshot. Require a single physical court, one enabled sport, future UTC bounds that touch, and at least one slot. Persist the immutable quote with ordered slot IDs, bounds, rule revisions, per-slot amount, total and expiry. A quote does not claim inventory. Unpriced slots produce a quote error. |
| Create hold or walk-in | Lock the court gate and take database time after acquiring it. Retire expired holds and release their claims. Verify current cell identities, eligibility and closure coverage. For a customer, verify owned, unexpired, unused quote and exact selection. Write booking, selected slots, one covering claim, retry identity, and outbox atomically. PostgreSQL rejects overlaps independently of caller or sport. Map SQLSTATE `23P01` to `409 SLOT_UNAVAILABLE`. A multi-slot failure leaves no partial reservation. |
| Confirm, expire or cancel | Lock court gate before Booking and claim rows. Confirm only verified payment on an active, unexpired hold. Release the claim and write expiry or cancellation events atomically. Late captured payments go to reconciliation. Call payment providers after commit. |

Gate-only operations must avoid acquiring a venue row lock later in the same transaction. Use ordinary Catalog snapshot reads once holding court gates. A venue-level closure also applies to newly registered courts. Court creation under the venue lock registers its gate and initializes existing closure coverage before the court becomes eligible. Booking owns the interval constraint and the future source-to-coverage reconciliation. The current Catalog closures are already persisted. Integrating them requires a rollout backfill and validation of existing intervals before enabling slot writes.

The public maintenance command returns the stable identity and requested interval of its own source record. Internal coverage segments can merge or split as other sources change. Build coverage by taking the union of source ranges for the affected court under the gate. Update only affected segments and preserve released claims for audit.

```mermaid
sequenceDiagram
    actor Customer
    participant Pricing
    participant Booking
    participant DB as PostgreSQL
    Customer->>Pricing: Quote consecutive slot IDs
    Pricing-->>Customer: Immutable quote and expiry
    Customer->>Booking: Create hold with quote and retry key
    Booking->>DB: Lock court gate and read database time
    Booking->>DB: Retire expired claims and recheck current eligibility
    alt Valid quote and no overlap
        Booking->>DB: Commit booking, covering claim and outbox
        Booking-->>Customer: Hold and expiry
    else Invalidated selection or conflicting claim
        Booking->>DB: Roll back attempted hold
        Booking-->>Customer: Conflict and refresh availability
    end
```

## Persistence and indexes

Extend the [database ERD](../database-erd.md) during implementation. Add an Availability-owned grid revision keyed by `(court_id, effective_local_date)` with a duration check. Track the generated source stamp per court and local date, including a version that changes when an exception is replaced. Keep the slot identity uniqueness and composite slot/court foreign keys in the ERD. Use a court/start index for bounded ordered slot reads and the active-claim GiST index for overlap queries. A missing or stale source stamp queues regeneration. Booking's write must validate against current source inputs even if the availability projection still shows the old grid.

PS-052 creates the slot table and its PostgreSQL constraints in Flyway V16. The active slot exclusion constraint prevents overlapping UTC intervals on the same court. Withdrawn rows remain as history and can overlap active replacement intervals with different bounds. Regeneration reuses an existing row for identical bounds. Slot prices are nullable indicative amounts in paise. Grid and calendar source stamps are introduced with generation. V16 creates and indexes a new empty table, so there is no slot data backfill.

PS-053 adds effective-dated grid settings in V17 and generation ownership by local day. `GenerateSlots.generate` reconciles one court and day in one transaction, reading current Calendar inputs after locking the court gate. The periodic job reads the current rolling horizon and is opt-in through `PLAYSLOT_SLOT_GENERATION_ENABLED=true`. It runs after 60 seconds and then every 15 minutes by default. Existing inventory with no generation ownership and slots already started remain untouched. Future generation-owned slots can be withdrawn and restored under the same ID without erasing their prices. V17 leaves existing rows unowned and requires no backfill.

PS-056 adds claim-aware calendar edits under the same court gates. Regeneration keeps existing cells that overlap a confirmed booking or unexpired hold. Booking claim commands, staff grid-configuration commands, and event-triggered regeneration remain subsequent integration work.

## Scheduled inventory generation

PS-057 shares one configurable horizon between the scheduler, slot generation, reopening, and public availability. The scheduler remains opt-in with `PLAYSLOT_SLOT_GENERATION_ENABLED=true`.

| Backend environment variable | Default | Behavior |
| --- | ---: | --- |
| `PLAYSLOT_SLOT_GENERATION_HORIZON_DAYS` | 31 | Venue-local dates including today, from 1 to 31. |
| `PLAYSLOT_SLOT_GENERATION_INITIAL_DELAY_MS` | 60000 | Delay after startup. |
| `PLAYSLOT_SLOT_GENERATION_DELAY_MS` | 900000 | Delay from the end of a run to the next attempt. |
| `PLAYSLOT_SLOT_GENERATION_MAX_ATTEMPTS` | 3 | Attempts per court and date, from 1 to 5. |
| `PLAYSLOT_SLOT_GENERATION_RETRY_BACKOFF_MS` | 250 | First transient retry delay, from 0 to 10000 ms. The delay doubles on each subsequent retry. |

A nonblocking PostgreSQL advisory lock lets one replica run the sweep. The lock reserves one database connection until the sweep finishes. Keep the database pool at two connections or more and allow the lock transaction to remain idle between court-day writes. Each day commits in a separate transaction under its court gate. A replica that skips a run tries again at its next tick. A restart can safely rerun completed dates. Failed court-days are retried on the next sweep if still in the horizon.

Micrometer records `playslot.slots.generation.runs`, `duration`, `days`, `retries`, and `slots` under the same prefix. The run outcome tags are `completed`, `partial`, `failed`, and `skipped`. Slot changes distinguish `activated` and `withdrawn`. Failure logs identify the court, date, attempt count, and exception type. Court IDs and dates stay out of metric tags. Metrics are available to the configured registry without changing public Actuator access.

## Pricing rules

- One immutable, effective-dated rule revision defines INR paise **per slot** for a court and sport. The latest revision on or before the slot's venue-local date applies. Precedence is peak window, then the weekday (Monday–Friday) or weekend (Saturday–Sunday) rate, then the base price. Peak windows are half-open and match the slot's local **start**, including repeated wall-clock times. Overlapping peak windows on the same ISO weekday and revision are rejected. An amount applies to the entire fixed cell without proration. A grid duration change requires a matching rate revision before new cells on that grid can be quoted.
- Persist integer paise in the price rule, quote line, and quote total. Preserve the ERD's safe-integer upper bound and use checked addition. MVP online checkout requires a positive total. No active rule produces a null indicative price. A price update applies to new quotes according to the local appointment date and leaves already-issued, unexpired quotes unchanged if their inventory selection is still valid.
- Reuse the same rule evaluation for indicative pricing and quote price before customer adjustments. Search's existing projection advertises a public 60-minute price only when consecutive eligible slots on the same court and sport cover the full elapsed hour. For a 15- or 30-minute grid, sum those cells. Missing, stale, or noncontiguous cells produce no indicative offer. Search stays advisory.

PS-054 adds the Pricing-owned rule tables in Flyway V18. Owners and managers configure an enabled sport on their court with `PUT /api/v1/partner/venues/{venueId}/courts/{courtId}/price-rules/{sportId}/{effectiveFrom}`. Send `durationMinutes`, `basePaise`, and optional `weekdayPaise`, `weekendPaise`, and `peaks`. Each peak has `isoWeekday` (1–7), `startMinute`, `endMinute` and `pricePaise`. Split an overnight peak into two day-scoped windows. A normalized retry returns the existing revision. A different payload for the same date returns `409 REVISION_CONFLICT`. New revisions use the current venue-local date or a future date.

The internal `PricingRules.price` operation takes prevalidated consecutive slot bounds from one court and sport and returns rule IDs, a rate source for each line, and a checked total in paise. A missing effective revision or a duration mismatch yields an unpriced result. A total outside the supported range is rejected. Booking quote persistence and feeding the Search offer projection remain separate integration work.

## Implementation verification

| Scenario | Expected result |
| --- | --- |
| Adjacent, overnight, closed and exception windows | No partial cells. The exception replaces the day. Midnight adjacency is legal. |
| Spring-forward, fall-back, skipped date and 30-minute transition | No duplicate UTC identity. Repeated labels show offsets. No cell crosses the venue day boundary. |
| Two sports, overlapping channels and adjacent bookings | A concurrent hold and walk-in for the same court and time cannot both commit. Adjacent claims can commit. |
| Schedule or grid changes race with a hold | One operation observes the other under the gate. A protected booking never loses eligibility through a committed edit. |
| Venue-wide closure plus court closure and cancellation | Remaining sources still block overlapping cells. A booking overlap rejects the whole command. |
| Duplicate generation, stale revision and process restart | Same interval retains its ID. Obsolete rows stay historical. Retry safely converges on the latest revision. |
| Expiry versus confirmation and duplicate retries | Only one lifecycle outcome commits. Exact deadline is expired. Late capture is reconciled. |
| Rule boundary, missing price, quote expiry and rate change | Correct integer price, explicit unpriced result, and no silent repricing of a valid quote. |

The five-minute hold remains a separate proposed product default from ADR 0002.
