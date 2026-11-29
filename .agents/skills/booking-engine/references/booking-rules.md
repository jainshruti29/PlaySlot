# PlaySlot booking rules

A court is the physical inventory unit even when it supports multiple sports. Use one database-backed conflict policy for online bookings, walk-ins and maintenance blocks. Treat adjacent half-open intervals as compatible. Store timestamps in UTC and render them in the venue time zone.

Model pending payment, confirmed, expired and cancelled bookings with guarded transitions. Track provider payment and refund processing separately. Create or release all slots in a multi-slot hold in one transaction. Resolve expiry versus confirmation against authoritative persisted state. The architecture proposes a five-minute hold. Keep the duration configurable and verify the chosen policy before relying on it.

Validate provider payment identity, currency and amount before confirming. When a verified success arrives after expiry, keep any replacement reservation intact and reconcile the payment for refund or operational review according to policy. Use durable idempotency for booking, webhook and refund writes. Persist events transactionally when downstream work must survive restarts.

Verify simultaneous holds, customer versus maintenance races, expiry before confirmation, late success after resale, duplicate or out-of-order callbacks, cancellation and recovery after a commit or provider failure.
