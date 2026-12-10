# PS-033 — Venue lifecycle and authorization

**Status** Proposed implementation design. The [OpenAPI contract](openapi.yaml) is the HTTP reference. The [modular monolith ADR](../adr/0001-modular-monolith.md), [court inventory ADR](../adr/0002-postgresql-court-inventory.md), and [identity RBAC matrix](identity.md) govern cross-module behavior.

## Ownership and data model

| Model | Storage and rules |
|---|---|
| Venue | Catalog owns `catalog.venues`. Use a UUID, name, structured address, PostGIS point, IANA time zone, publication state, aggregate version, and UTC audit timestamps. A venue contains physical courts. Court IDs and existing booking references survive withdrawal. |
| Address | Treat line 1, optional line 2, locality, region, postal code, and ISO country code as a value object. Trim values, validate required fields and supported country at the boundary, and preserve country-specific postal formatting. Publish only the facility address. Contact and applicant information stays outside the public DTO. |
| Location | Store one `geography(Point,4326)` value with longitude first at the PostGIS boundary. HTTP fields are named latitude and longitude and must be supplied together. Reject nonfinite and out-of-range coordinates. Search uses the published-venue GiST index. The pin and postal address are independently supplied and reviewed together. |
| Amenities | Catalog owns a stable code directory and a venue join keyed by venue ID and amenity code. Only active codes can be newly attached. Writes replace the complete set and reject duplicates or unknown codes. Public reads expose codes for UI localization. |
| Media | Catalog owns ordered venue images with opaque media ID, storage key, venue ID, alt text, and status (`PENDING`, `READY`, `REJECTED`). A verified upload becomes `READY` after format, size, and safety checks. Updates reference only ready media for that venue. The first image is the cover. Public reads expose a delivery URL and alt text, with no private object key or upload grant. |
| Ownership | Venue Partnerships owns active `OWNER`, `MANAGER`, and `OPERATOR` memberships. `PARTNER` is a platform prerequisite and approved partner status is required to create a venue. Creation grants the creator `OWNER` in the same transaction as the draft. Membership changes use an audited Partnerships workflow and preserve at least one owner. Ownership transfer requires a separate controlled workflow. |
| Approval | Administration records decisions against the submitted content version, with actor, UTC time, decision and reason code. Catalog persists the effective approval state and applies publication transitions. Resolve review details through restricted queries. Do not put reviewer notes in public venue responses. |

```mermaid
classDiagram
  Venue "1" *-- "1" Address
  Venue "1" *-- "1" Location
  Venue "1" o-- "*" Amenity
  Venue "1" *-- "*" Media
  Venue "1" *-- "*" Court
  Venue "1" <-- "*" VenueMembership : venue ID
  Venue "1" <-- "*" ApprovalDecision : venue ID and version
```

## Approval and publication

Approval and publication are separate. Effective public visibility requires `APPROVED` and `PUBLISHED`.

```mermaid
stateDiagram-v2
  [*] --> NOT_SUBMITTED
  NOT_SUBMITTED --> IN_REVIEW: owner submits
  IN_REVIEW --> APPROVED: administrator approves
  IN_REVIEW --> CHANGES_REQUESTED: administrator requests changes
  CHANGES_REQUESTED --> IN_REVIEW: owner resubmits
  APPROVED --> NOT_SUBMITTED: reviewable content changes
  APPROVED --> SUSPENDED: administrator suspends
  SUSPENDED --> CHANGES_REQUESTED: administrator reopens
```

| Action | Actor and preconditions | Result |
|---|---|---|
| Create | Approved partner | `DRAFT` and `NOT_SUBMITTED`. Write venue and creator membership together. |
| Submit | Active owner. Draft or withdrawn, complete fields, at least one eligible court, and qualifying media ready if attached. | Freeze reviewable content while `IN_REVIEW`. Store the new aggregate version as the submitted version. |
| Decide | Administrator with venue-approval capability. The decision must match the in-review version. | Approve or request changes. Publication stays private until the owner publishes. |
| Publish | Active owner. Approved current content and eligible court configuration. | Set `PUBLISHED` and publish a versioned visibility event after commit. |
| Withdraw | Active owner of a published venue. | Set `WITHDRAWN`. Approval remains valid until reviewable content changes. |
| Suspend or reopen | Administrator with venue-approval capability and a reason. Suspension requires approval. | Suspension sets approval to `SUSPENDED` and withdraws a published venue. Reopening permits correction and resubmission without restoring visibility. |
| Edit | Active owner or manager. Reviewable changes are allowed in draft or withdrawn state outside `IN_REVIEW` and `SUSPENDED`. | Changes to the name, address, point, amenities, or media invalidate approval. Initially set time zone at creation. Changing it after scheduling needs a separate migration workflow. |

Approval decisions, membership checks and version changes must share the transaction for each command. Recheck active membership inside writes and resolve a court's venue from its persisted record. For publication changes that affect slot eligibility, acquire affected Booking court gates in stable UUID order before writing venue visibility, recheck the court set under the venue lock, and retry the transaction if it changed. New-court creation can register its new, unshared gate while holding the venue lock. Hold creation rechecks effective visibility after acquiring its court gate. Withdrawal and suspension stop new public holds and hide discovery results. Existing bookings, payments, and cancellations continue using their existing policies. Versioned outbox events refresh search and invalidate caches. Public detail and hold creation read authoritative visibility, so stale discovery results cannot reopen booking.

## HTTP and authorization

| Surface | Contract |
|---|---|
| Public | `GET /api/v1/venues/{venueId}` returns the public projection or `404` for missing or hidden venues. `GET /api/v1/discovery/venues` uses the same visibility policy. Public payloads omit workflow state, versions, reviewer notes, membership and private media metadata. |
| Partner | `POST /api/v1/venues` creates a draft. `GET /api/v1/partner/venues/{venueId}` gives active members the private projection. `PATCH /api/v1/venues/{venueId}` edits catalog details. `POST /api/v1/partner/venues/{venueId}/lifecycle` accepts `SUBMIT`, `PUBLISH`, or `WITHDRAW` from an active owner. |
| Administration | `GET /api/v1/admin/venues/{venueId}` reads the review projection. `POST /api/v1/admin/venues/{venueId}/decisions` accepts `APPROVE`, `REQUEST_CHANGES`, `SUSPEND`, or `REOPEN`. Enforce both `ADMIN` and the explicit approval capability and record the audit decision. |

Private requests without valid credentials return `401`. Members with insufficient privileges receive `403` for in-scope venues. Missing venues and out-of-scope memberships return the same `404`. Managers may edit catalog details and operators may read permitted operational details. Neither role can submit, publish, withdraw, or grant ownership. An administrator has no general partner bypass.

Venue commands use the existing idempotency convention for the actor, route and canonical body. Versioned commands supply `expectedVersion`. Return `409 VERSION_CONFLICT` for stale versions and `409 VENUE_TRANSITION_INVALID` for blocked transitions. A repeated idempotency key with the same body returns its original result after rechecking authorization. Return `400` for invalid fields. Approval actor identity and venue membership IDs are server-derived. Ownership transfer remains a separate workflow.

Private photo URLs require authorization on every request. Public delivery serves only published, attached media and rechecks visibility after withdrawal. Publication requires at least one eligible court. Withdraw the venue before removing its last eligible court.

## Venue photos

Owners and managers upload JPEG or PNG through `POST /api/v1/partner/venues/{venueId}/media` with multipart fields `photo` and `altText` plus an `Idempotency-Key` header. The API permits up to 12 photos per venue and 8 MiB per image. It checks the declared type against the decoder, limits dimensions to 4,096 per side and 12 megapixels, and re-encodes the image before storage to discard upload metadata. The upload is an edit to a private venue and invalidates prior approval. The first ordered attachment is the cover.

Venue responses include photo IDs, alt text, and API URLs. Members and designated reviewers have scoped preview routes. Public routes require an approved, published venue. The application mediates both local and S3 retrieval and sends `Cache-Control: no-store`. Storage uses generated IDs and a private S3 bucket in production. A failed database transaction triggers best-effort object cleanup. A process crash or an unknown commit outcome may require an orphan reconciliation job.

## Operating hours and maintenance

Venue members read a local calendar date at `GET /api/v1/partner/venues/{venueId}/hours?date=YYYY-MM-DD`. Owners and managers append dated weekly revisions at `POST /hours` and replace a date's opening windows at `PUT /hours/exceptions/{date}` within the same venue path. A date selects the latest effective weekly revision and then applies its exception, if present. An exception replaces the entire local day, including any overnight spillover. A closed day has no windows.

Weekly entries use ISO weekdays and local minutes. An end earlier than its start rolls forward and is split at midnight, including from Sunday to Monday. Equal endpoints are invalid. End minute 1440 represents midnight at the end of the day. Exception intervals stay within one local date. Adjacent intervals are accepted and overlaps are rejected in application validation and PostgreSQL. A revision applies to the normalized windows for each date starting on its effective date.

Owners may change the IANA timezone before the first calendar record and outside publication or review. Revisions retain their timezone. Weekly hours are wall-clock values. Maintenance takes offset-qualified instants and is stored in UTC. The calendar calculates the day boundary with venue timezone rules, so DST days may span 23 or 25 hours. The [slot inventory LLD](slot-inventory.md) defines the generation policy for wall-clock gaps and overlaps.

Owners, managers, and operators can add or cancel maintenance closures. A closure covers the venue or one of its courts. Overlaps within the same scope are rejected. A venue-wide closure can overlap a court closure because both apply for their full durations. Cancellation retains the record. Calendar mutations serialize with court inventory gates. The day response returns opening hours and closures separately, and public availability applies both.

PS-056 allows owners and managers to set or clear a court's date exception at `PUT` or `DELETE /api/v1/partner/venues/{venueId}/courts/{courtId}/hours/exceptions/{date}`. The PUT uses the venue exception payload. Its windows narrow the venue's effective hours for that court, or close the court for the day when `closed` is true. DELETE restores the venue's hours for that court. Within the generation horizon, both commands reconcile generated slots before returning.

The existing closure POST blocks a future interval, and DELETE reopens its remaining time and reconciles the affected days within the generation horizon. Weekly schedules, venue exceptions, court exceptions, and new closures use the existing court gates to check confirmed bookings and unexpired holds. If the change would affect protected inventory, it returns `409 RESERVED_INVENTORY` and rolls back. A closure can be reopened independently while any other overlapping closure continues to apply. Calendar edits and their structured audit details commit together. Generation preserves cells referenced by active reservations.

## Implementation verification

PS-036 implements owner applications, draft creation, owner submission, and independent administration review. A customer submits their own application at `POST /api/v1/partner/onboarding` and reads it with `GET` on the same path. A designated administrator adjudicates it at `POST /api/v1/admin/owner-applications/{applicantId}/decisions` with `APPROVE` or `REJECT` and a reason code. Approval grants only `PARTNER`; it creates no memberships on other venues. An administrator must also have a trusted grant in `venue.onboarding_reviewers`. Provision that grant through controlled database administration. The API exposes no grant operation.

Approved partners create a draft and receive its first `OWNER` membership atomically. Owners submit a private draft for profile review, and a reviewer without membership in that venue can approve it or request changes. Profile review can happen before court setup and leaves the venue private. Approval and role changes write audit rows in the same transaction, including actor, target, action, UTC timestamp and reason code for decisions. Venue commands use version checks and persist successful responses for idempotent replay.

PS-037 adds public retrieval, versioned profile edits, publication and withdrawal. An owner or manager can register a physical court with enabled sports, which creates a Booking-owned inventory gate in the same transaction. Publication requires approval and an active court with an enabled sport. Withdrawal changes visibility and preserves the venue, its courts, memberships and inventory gates. The API validates ISO country codes and Indian PIN codes. Media attachment and delivery and search or booking integration remain separate work.

PS-038 adds court and turf configuration for multiple resources per venue. Each resource can support multiple sports and specify surface, capacity and indoor or outdoor placement. Existing resources default to type `COURT` and retain unknown optional attributes. Active members can list resources, and owners and managers can update them using the current version. Inactive resources can be reactivated. Retirement is terminal. Changing sports retains the old association as disabled, and a published venue must retain at least one eligible resource. Eligibility changes lock the Booking-owned inventory gate. Existing claim and booking checks remain integration work for the future booking model.

PS-035 introduces the venue, venue-sport, amenity, venue-amenity, media and membership tables. Hibernate Spatial maps the venue location as a WGS84 geography point. Catalog owns venue-level sport associations. Court-sport eligibility, approval history and lifecycle commands follow in their owning modules. The schema prevents duplicate memberships. Venue creation and ownership changes must enforce the minimum active owner rule transactionally.

- Reject partial coordinates, invalid zones, unknown amenities, another venue's media, and over-limit image collections.
- Verify eligible creation and rollback of a failed owner grant. Race membership revocation against a write and check missing, foreign, operator, manager, owner, and administrator paths.
- Test rejected and stale review decisions, idempotent retries, approve-and-publish, withdrawal, suspension, and resubmission. Verify that public projections omit private fields.
- Race withdrawal or suspension against a new hold and new court creation. Verify that existing bookings remain operable and that delayed search updates cannot authorize a new hold.
- Review the supported-country rules and media-upload policy before implementation.

## Venue approval management (PS-084)

Designated administrators open a venue from the Administration workspace,
review its profile and current version, and record a decision with a
reason code. The backend requires the administrator role and a
`venue.onboarding_reviewers` grant. Venue members cannot decide their
own venue's review, even if they have a reviewer grant.

Approval leaves the venue private until its owner publishes it. Rejection
returns it to `CHANGES_REQUESTED` for correction and resubmission.
Suspension applies to approved venues and atomically withdraws a public
listing. Existing bookings and inventory claims retain their state.
Each decision records the actor, reason, previous and resulting approval
states, resulting version and timestamp. Older history entries retain
the fields available when they were recorded.

The same transaction queues one email per current owner and decision.
An idempotent replay returns the original decision response and creates
no additional audit or email rows. The scheduler rechecks active owner
membership and account state before sending, allows up to five SMTP
attempts and leaves terminal failure records for inspection. A crash after
SMTP accepts the email can cause a repeat delivery. Set
`PLAYSLOT_VENUE_DECISION_EMAIL_ENABLED=false` to pause
dispatch while keeping queued records.
