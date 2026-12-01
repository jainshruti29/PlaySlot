# PS-023 — Identity domain and access control

**Status** Proposed for approval. This document specifies behavior for implementation. It does not change the existing API or database.

## Entities and ownership

Identity owns users, credentials, platform roles, permissions, and sessions. Venue Partnerships owns approval and membership. Resource modules enforce ownership and permissions through application ports. See the [database ERD](../database-erd.md) and [draft HTTP contract](openapi.yaml).

| Entity | Fields and relationships | Invariant |
|---|---|---|
| User | UUID, normalized email, password hash, status, creation and update times | Unique canonical email. Use an adaptive one-way password encoder with a versioned encoding. Never log credentials. |
| Role | Stable role code and display label. `user_roles` links users and roles and records grant and revocation metadata. | Platform roles are `CUSTOMER`, `PARTNER`, and `ADMIN`. Roles are additive. A partner or admin can act as a customer only with the customer role. |
| Permission | Stable capability code and description. `role_permissions` links role and permission by composite key. | Capability definitions and role mappings are seeded and reviewed. Individual user overrides and wildcard grants are outside this slice. |
| Refresh session | Family UUID and user FK, issued time, idle and absolute expiries, nullable revocation time and reason | One family per sign-in. Revocation is terminal. A fresh login creates a new family. |
| Refresh token | UUID and family FK, unique credential digest, issued and expiry times, nullable consumption time, nullable predecessor FK | One usable token per family. Each predecessor has at most one successor in that family. Store only a digest of the high-entropy opaque token. Keep consumed digests through family expiry for replay detection. |
| Venue membership | Venue and user composite key, venue role, grant and revocation metadata | Requires an active membership for the resource's venue. The platform `PARTNER` role alone grants no venue access. One effective membership role per user per venue. |

Proposed storage uses `identity.permissions`, `identity.role_permissions`, `identity.refresh_sessions`, and `identity.refresh_tokens` alongside the ERD's existing user and role tables. Index sessions by user and expiry and tokens by digest and family. Use UTC instants. Retain grants and revocations in the audit trail. Account IDs, session IDs, password hashes, and token digests remain internal except where an opaque identifier is needed by the signed token contract.

PS-024 implements the user, role, role grant, refresh session, and refresh token tables and their JPA mappings. Email storage uses trimmed, lowercase ASCII addresses, with PostgreSQL enforcing the canonical format and uniqueness. The token table stores 32-byte credential digests and enforces one unconsumed token per session. Permission tables remain design work.

## RBAC matrix

Every authenticated route requires an active user and session. Conditions in a cell are mandatory. An empty entitlement is shown as **Denied**. Roles combine by union of explicit grants.

| Capability | Anonymous | Customer | Venue owner | Venue manager | Venue operator | Administrator |
|---|---|---|---|---|---|---|
| `PUBLIC_DISCOVERY` | Published venues and slots | Published only | Published only | Published only | Published only | Published only |
| `PROFILE_SELF_READ` | Denied | Own profile | Own profile | Own profile | Own profile | Own profile |
| `BOOKING_SELF_WRITE`, `PAYMENT_SELF_ACCESS` | Denied | Own holds, cancellations, checkout, and refund status | Customer role required | Customer role required | Customer role required | Customer role required |
| `BOOKING_SELF_READ`, `NOTIFICATION_SELF_READ` | Denied | Own booking and notification summaries | Customer role required | Customer role required | Customer role required | Customer role required |
| `VENUE_CREATE` | Denied | Denied | Approved partner account | Approved partner account | Approved partner account | Denied unless independently an approved partner |
| `VENUE_CATALOG_WRITE` | Denied | Denied | Member venue | Member venue | Denied | Denied |
| `VENUE_OPERATIONS_WRITE` | Denied | Denied | Member venue | Member venue | Member venue | Denied |
| `VENUE_BOOKINGS_READ` | Denied | Denied | Member venue | Member venue | Member venue | Denied |
| `VENUE_REVENUE_READ` | Denied | Denied | Member venue | Denied | Denied | Denied |
| `VENUE_MEMBERSHIP_MANAGE` | Denied | Denied | Member venue, subject to grant constraints | Denied | Denied | Denied |
| `ADMIN_VENUE_APPROVAL`, `ADMIN_EXCEPTION_READ` | Denied | Denied | Denied | Denied | Denied | Platform approval and exception reads, including booking detail. Access audited. |
| `ADMIN_ACCOUNT_DISABLE`, `ADMIN_EXCEPTION_RESOLVE` | Denied | Denied | Denied | Denied | Denied | Explicit platform permission and audited action |

Venue role columns assume `PARTNER` and active membership. Venue creation instead checks partner approval because the venue and initial owner grant are created together. Catalog writes cover court and schedule management. Operations writes cover maintenance, walk-ins, and policy-permitted venue cancellations. Administrative workflows call the owning module and apply its state rules. An administrator has the explicit booking read entitlement described in the draft API for platform exceptions. Where applicable, venue and platform list queries filter by scope before pagination. There is no general administrator bypass.

Identity resolves platform permissions through `role_permissions`. Venue Partnerships maps `OWNER`, `MANAGER`, and `OPERATOR` to venue-scoped permissions in the matrix. This mapping is policy owned by Venue Partnerships and never turns a venue membership into a platform role.

An owner can grant or revoke manager and operator memberships within their venue. Owner transfers and administrator grants require separate controlled workflows. They cannot be granted by self-service, and ordinary membership updates must preserve at least one active owner. Treat missing membership or a resource in another venue as `404`. Return `403` when the caller lacks a required capability for a resource already in scope. Unauthenticated private calls receive `401`. Log privileged decisions with actor, target, result, and correlation ID. Keep personal data out of diagnostic logs.

### PS-028 implementation

Spring Security loads current platform roles from PostgreSQL for each authenticated request. Customer booking and payment writes require `CUSTOMER`, venue operations require `PARTNER`, cancellation admits either role, and the admin namespace requires `ADMIN`. These route checks are prerequisites for the owning module's authorization decision. Unknown routes outside the configured policies are denied by default.

The implemented `GET /api/v1/me` delegates to a method-secured profile reader that compares the account ID with the JWT subject. Customer-owned operations must compare the subject with the owning account from the authoritative resource record. Owner-only venue operations require `PARTNER` plus active ownership of the target venue. Resolve ownership from the venue membership record, apply the existing `404` visibility policy, and repeat the ownership check inside the write transaction. Administrator access requires an explicit admin capability for the operation. Booking, venue membership and administration handlers remain pending, and integration tests use test-only handlers and ownership fixtures to exercise their authorization gates. [Spring Security method authorization](https://docs.spring.io/spring-security/reference/servlet/authorization/method-security.html)

## Authentication and token lifecycle

Customer registration uses `POST /api/v1/auth/register` with a JSON `email` and `password`. The email is trimmed and stored in lowercase. Passwords must contain 15–128 Unicode characters and are hashed as supplied using salted, versioned PBKDF2-HMAC-SHA256 with 600,000 iterations. A single PostgreSQL statement creates the active account and its `CUSTOMER` grant.

Well-formed registration attempts return an empty `202` with `Cache-Control: no-store` for both new and existing normalized addresses. Invalid input returns `400 VALIDATION_ERROR`. Duplicates preserve the existing account and password, including during concurrent submissions. This design removes disclosure through the registration response. It leaves registration timing and availability controls for deployment. [Spring Security password storage](https://docs.spring.io/spring-security/reference/7.0/features/authentication/password-storage.html)

1. **Login** — `POST /api/v1/auth/login` normalizes email, applies rate limits, and verifies the password with the configured encoder. Use uniform invalid-credential responses for missing users, disabled users, and bad passwords. Verify a dummy hash on unknown accounts. Recheck active status under the account lock before creating a refresh family. Return the signed access token and raw opaque refresh token only after the transaction commits. Token responses use `Cache-Control: no-store`.
2. **Authenticate a request** — Validate JWT signature against trusted keys, restrict algorithms, and verify issuer, audience, expiry, and any not-before claim. Use `sub` as the user UUID, `sid` as the session family UUID, and `jti` as a token identifier. Keep authorization data server-side. Check the current account and session and resolve current grants for private requests. The owning module checks the current membership and resource scope. A committed disable, logout, or grant revocation affects subsequent authorization checks. A request already authorized may complete unless the operation repeats the authorization check inside its write transaction. Deny access if authoritative checks are unavailable.
3. **Refresh** — `POST /api/v1/auth/refresh` looks up the digest, locks user then family, and checks expiry, account status, revocation, and consumption. Mark the presented token consumed and insert one successor in the same transaction. Advance the idle deadline within the absolute limit. Reuse of a consumed token in a live family revokes the family and commits before returning `401 INVALID_CREDENTIALS`. Invalid, expired, or revoked tokens also return `401`. Clients serialize refreshes for a shared session. A lost rotation response can require signing in again.
4. **Logout** — `POST /api/v1/auth/logout` revokes the matching token family, including when a known consumed token is used to identify it. It returns `204` for unknown or already-revoked tokens. Other device sessions remain active. Disable and credential reset revoke all families under the user lock.
5. **Expiry and key rotation** — Reject expired access tokens and refresh sessions at the configured deadline. Proposed starting values are 10 minutes for access, seven days of refresh inactivity, and a 30-day absolute refresh limit. Keep signing keys outside the repository, sign with the active key, and retain retired verification keys through the maximum token lifetime and allowed clock skew. Emergency key withdrawal invalidates affected access tokens.

The initial contract uses bearer access tokens and refresh tokens in request bodies over TLS. The native client stores refresh credentials using platform-protected storage. Apply rate limits to sign-in and refresh. Protect privileged administration with MFA before production access is enabled. [Spring Security JWT validation](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html) · [RFC 9700 refresh-token rotation guidance](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.14.2)

PS-026 implements login, refresh, logout, and the bearer-protected `GET /api/v1/me`. Access tokens expire after 10 minutes. Refresh sessions use seven days of inactivity and a 30-day absolute limit. Spring Security verifies HS256 signatures using the configured environment key, validates the issuer and audience, and resolves the account, refresh family, and current role grants from PostgreSQL on each authenticated request. Set `PLAYSLOT_JWT_ISSUER` and `PLAYSLOT_JWT_AUDIENCE` per deployment. Replacing the single configured signing key immediately invalidates outstanding access tokens. Overlapping key rotation and request rate limiting remain deployment work.

## Browser token storage and CSRF

Keep both tokens in the current tab's memory. Discard them on reload or tab close and require sign-in again. Keep tokens out of cookies, Web Storage, IndexedDB, URLs, and client telemetry. Send access tokens in the `Authorization: Bearer` header and refresh tokens in JSON bodies for refresh and logout. Use same-origin requests through the web proxy and HTTPS in deployed environments. Send browser requests with `credentials: "omit"`.

Use one in-flight refresh per session. On success, replace both tokens together before releasing waiting requests. If refresh returns `401` or the response is lost, clear both tokens and require sign-in. On logout, clear local credentials and stop waiting requests even when the server cannot confirm revocation. Discard responses from refreshes that finish after logout. The server accepts a known consumed refresh token for logout, so logout can revoke the family even if a concurrent refresh already rotated its token.

The API is stateless and accepts credentials the browser must explicitly attach. Auth POST routes require JSON, cross-origin browser requests have no CORS grant, and the API ignores cookies as an authentication source. Spring's CSRF exemption is scoped to `/api/**` under this design. Keep default CSRF protection elsewhere. Revisit CSRF protection before introducing cookies or other automatically attached credentials. In-memory storage limits token persistence and still exposes tokens to scripts executing in the page, so preserve the web application's XSS controls. [Spring Security CSRF guidance](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)

## Account and session states

| State | Allowed behavior and transitions |
|---|---|
| Account `ACTIVE` | Sign-in, refresh, and scoped operations are allowed. An authorized disable moves it to `DISABLED`, revokes all families, and records an audit event. |
| Account `DISABLED` | Sign-in, refresh, and private requests fail. Authorized reactivation restores eligibility and requires fresh sign-in. |
| Family `ACTIVE` | One unconsumed token can rotate. Logout, replay, account disable, or credential reset revokes the family. |
| Family `EXPIRED` | Derived when idle or absolute expiry is reached. Further refreshes fail. |
| Family `REVOKED` | Terminal. Further access and refresh checks fail. |

Credential recovery UI, inactivity controls, and user deletion are outside this slice.

## Email verification and recovery


Both flows accept JSON. Request a code by posting `{"email":"..."}` to `/api/v1/auth/email-verification/request` or `/api/v1/auth/password-reset/request`. A well-formed request returns an empty `202` for known, unknown, ineligible, and throttled accounts. The server queues eligibility checks and SMTP delivery. Verification is explicitly requested. Existing sign-in eligibility continues to depend on the account's active status.

Post `{"token":"..."}` to `/api/v1/auth/email-verification/confirm`, or include `password` and post to `/api/v1/auth/password-reset/confirm`. Successful confirmation returns `204`. Invalid, expired, used, or throttled codes receive a generic `400 INVALID_CHALLENGE`. Verification expires after 60 minutes and reset after 15 minutes. PostgreSQL stores SHA-256 digests of random 256-bit codes, bound to the account and purpose. Issuing a new code supersedes the previous one for that purpose. Single-use consumption and the account update share a transaction. A password change revokes all refresh families for the account and therefore invalidates their access tokens.

PostgreSQL enforces fixed 15-minute windows across backend instances. Requests have a limit of three per normalized email and purpose and 30 per source address. Confirmations have a separate 30-per-source limit. Source identity is the server-resolved remote address. Configure trusted client address resolution at the edge before deploying behind a proxy. SMTP delivery uses a bounded in-process queue. Failed or interrupted delivery requires a fresh request. Production operations should prune expired challenge and rate-limit rows and monitor mail delivery without recording codes.

## Profile management

`GET /api/v1/me` returns the caller's account ID, current roles, email, verification flag, and optional display name. `PATCH /api/v1/me` accepts only `displayName`, trimmed and limited to 80 characters. Protected fields and unknown properties are rejected. The service derives the account ID from the verified bearer token and enforces ownership at the method boundary.

`POST /api/v1/me/password` requires the current password and a different password that meets the registration policy. The transaction rechecks the verified hash under the account lock, updates the hash, revokes all refresh families, and invalidates pending reset codes. Sign in again with the new password after a successful change.

## Approval and implementation verification

Review the venue-manager and operator grants, owner-only revenue, administrator exception scope, token durations, browser session policy, MFA requirements, and the cost of authoritative checks on private requests. These choices remain proposed until approved.

Implementation tests should cover concurrent refresh and replay, lost refresh response, disable/reactivation, logout across devices, issuer and audience mismatch, signing-key rotation, role removal, cross-venue reads and writes, filtering before pagination, and unavailable authorization storage. Use a fixed clock for expiry boundaries and PostgreSQL integration tests for rotation and revocation transactions.
