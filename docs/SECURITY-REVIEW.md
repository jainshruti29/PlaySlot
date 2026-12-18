# PlaySlot security review

**Review date** 2026-12-10

**Baseline** `bc4578c` on `main`

**Release decision** Hold public launch pending SEC-01. The scope is the checked-in application and deployment design. Production ingress, identity policy, and AWS configuration require evidence from staging.

## Findings and remediation

PS-100 added application rate limits for sign-in and registration before password hashing. Login allows 12 attempts per normalized email and 200 per source in a 15-minute window. Registration allows 6 per normalized email and 100 per source. The endpoints use the servlet remote address and the same response for exhausted budgets regardless of account existence. Verify trusted proxy handling, ingress budgets, and strong administrator authentication in staging before closing SEC-01 for public launch. [PS-100 execution report](TEST-EXECUTION-PS-100.md)

| ID | Priority | Evidence and impact | Remediation and closure evidence |
| --- | --- | --- | --- |
| SEC-01 | High · Release blocker | Sign-in performs password hashing for known and unknown accounts. Registration also hashes passwords. The application limits recovery by source and purpose-specific email, but the login and registration flows have no equivalent throttling. The planned deployment has no verified ingress rule for these routes. This leaves public authentication exposed to automated credential guessing and repeated expensive requests. [Authentication service](../backend/src/main/java/com/playslot/identity/application/AccountAuthentication.java) · [Recovery service](../backend/src/main/java/com/playslot/identity/application/AccountRecoveryService.java) · [Deployment ADR](architecture/adr/0004-aws-deployment-topology.md) | Before public launch, apply a shared limit to login and registration before hashing, using a normalized account key and trusted client-source information. Add ingress request budgets and monitoring. Preserve uniform authentication and registration responses. In staging, verify the documented threshold across two instances, recovery after the window, and continued sign-in for a separate account. Confirm trusted proxy handling and require strong authentication for administrator access. |
| SEC-02 | Medium · Deployment hardening | Customer and venue data reviewed are rendered as text. The map's HTML argument receives a generated number. Hosted Razorpay adds an external script dependency, and the proposed portal deployment has no verified Content Security Policy. Session tokens are held in memory, where injected script would still have access. [Session code](../frontend/src/auth/session.ts) · [Map](../frontend/src/discovery/VenueMap.tsx) · [Checkout loader](../frontend/src/booking/razorpayCheckout.ts) | Apply a host-level CSP with narrowly scoped checkout, map, and API origins. Exercise sign-in, map rendering, and test checkout in report-only mode before enforcement. Verify the enforced policy in staging. |
| SEC-03 | Operational verification | Upload authorization, content inspection and bounded re-encoding are implemented. The S3 adapter writes UUID-derived keys using the runtime AWS identity. The repo does not establish deployed bucket and IAM settings. [Photo application service](../backend/src/main/java/com/playslot/venue/application/ManageVenuePhotos.java) · [Image validation](../backend/src/main/java/com/playslot/venue/application/VenueImageValidation.java) · [S3 adapter](../backend/src/main/java/com/playslot/venue/infrastructure/storage/S3VenuePhotoStorage.java) | Verify S3 public access blocks, encryption and least-privilege runtime access to the media prefix. From staging, confirm anonymous object requests are denied and private images are readable only through authorized API routes. Validate ingress upload limits and review media cleanup alerts. |

## Defensive review evidence

| Area | Evidence |
| --- | --- |
| Broken access control | Spring Security denies unmatched requests, reads roles from active sessions, and restricts routes by role. Application services scope bookings, payments, support cases, reports, and venue files by ownership or membership. Existing integration assertions cover cross-owner denial, permission changes, customer/admin separation and review audit. [Security configuration](../backend/src/main/java/com/playslot/config/SecurityConfiguration.java) · [Payment and operations integration tests](../backend/src/test/java/com/playslot/PaymentSchemaIT.java) · [Identity and venue integration tests](../backend/src/test/java/com/playslot/FlywayMigrationIT.java) |
| SQL and spreadsheet injection | Reviewed search, booking, venue, pricing, and reporting JDBC paths. Caller values are bound; selected SQL fragments come from application-controlled branches. CSV export quotes delimiters and neutralizes spreadsheet formulas in venue and court labels. [Search adapter](../backend/src/main/java/com/playslot/search/infrastructure/PostgresNearbyVenues.java) · [CSV regression](../backend/src/test/java/com/playslot/administration/api/ActivityReportCsvTest.java) |
| XSS and CSRF | Reviewed React text rendering, Leaflet markers and the hosted checkout entry. API authorization uses explicit bearer headers or JSON credentials, with no cookie-based session authority. The bearer resolver rejects query and form credentials. The existing integration suite checks cross-origin preflight and rejects browser credential shortcuts. This conclusion depends on preserving that credential model. [Security configuration](../backend/src/main/java/com/playslot/config/SecurityConfiguration.java) |
| Secrets and payment integrity | JWT signing fails startup without at least 32 decoded bytes. The decoder pins the algorithm and validates issuer, audience, expiration, token use, and live session identity. The webhook validates the signature over raw bytes and binds the event to the configured account before recording it. Reviewed configuration references and scanned tracked secret filenames and common private-key and token markers with filename-only output. No marker matched. The check was limited to the tracked snapshot. Verify managed secret injection and rotation in staging. [JWT configuration](../backend/src/main/java/com/playslot/config/AccessTokenConfiguration.java) · [Webhook controller](../backend/src/main/java/com/playslot/payment/api/RazorpayWebhookController.java) |
| Uploads and resource use | Multipart and file reads are bounded. PNG/JPEG content is matched to the decoder, dimensions and pixels are capped before decoding, and images are re-encoded. Existing tests cover wrong type, malformed content, oversize input and foreign ownership. Recovery uses PostgreSQL-backed request budgets while preserving uniform responses. Login/registration and deployment findings are tracked above. [Image validation](../backend/src/main/java/com/playslot/venue/application/VenueImageValidation.java) · [Recovery service](../backend/src/main/java/com/playslot/identity/application/AccountRecoveryService.java) |

## Checks executed

- `npm audit --json` reported zero vulnerabilities for the frontend lockfile.
- The CI-pinned OSV Scanner checked 210 Maven SBOM components and 327 npm lockfile packages and reported no issues. The backend SBOM included test dependencies. These results reflect the advisory databases at review time.
- The backend standard test run passed 53 tests, including HTTP security denials, error redaction, the CSV guard, and architecture and OpenAPI checks.
- All 33 payment and operations integration tests passed on rerun. The initial run exposed a notification test assumption about queue ordering. The worker orders by eligibility time before decision ID. The corrected test checks how many deliveries were attempted and completed regardless of which eligible event runs first.
- The identity and upload evidence cited above comes from the prior baseline integration run. No live deployment or provider credentials were used in this review.

## References

- [OWASP Top 10:2025](https://top10.owasp.org/)
- [OWASP Secure Application Development Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Secure_Application_Development_Cheat_Sheet.html)

## Copyable Codex prompt

```text
Review PlaySlot against relevant OWASP risks. Cover access control, injection,
XSS, CSRF, secrets, file uploads and rate limiting. Use source review and
authorized defensive regression tests. Run available dependency and secret
checks and report the actual scope and results. Document evidence, impact,
remediation and closure criteria for each finding. Identify release blockers
and distinguish repository evidence from staging checks. Follow AGENTS.md
and commit verified changes locally. Push only with explicit authorization.
```
