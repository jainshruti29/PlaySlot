# PlaySlot architecture

This document describes the target system for the PlaySlot marketplace. The repository currently contains local infrastructure and engineering documentation. AWS services, application modules, and the production topology below are design proposals where indicated. The [project baseline](../PROJECT-CONTEXT.md) governs product scope. The [decision register](#architecture-decisions) records architectural choices and their status.

## C4 level 1 — System context

```mermaid
flowchart LR
  customer["Customer<br/>Finds venues and books courts"]
  partner["Venue partner<br/>Operates facilities and court schedules"]
  admin["Platform administrator<br/>Approves venues and handles exceptions"]
  playslot["PlaySlot<br/>Sports venue discovery and court booking system"]
  payments["Razorpay<br/>External payment provider"]
  messaging["Messaging provider<br/>External email or SMS delivery"]

  customer -->|"Searches, holds, pays, cancels, reviews"| playslot
  partner -->|"Manages venues, schedules, pricing and revenue"| playslot
  admin -->|"Reviews approvals, disputes and audits"| playslot
  customer -->|"Completes checkout"| payments
  playslot -->|"Creates orders and requests or reconciles refunds"| payments
  payments -->|"Sends payment and refund webhooks"| playslot
  playslot -->|"Requests booking and refund messages"| messaging
  messaging -->|"Delivers notifications"| customer
```

Customers, partners, and administrators act through PlaySlot. Razorpay handles checkout and exposes provider transaction results. PlaySlot records booking outcomes after server-side verification. The messaging provider and enabled delivery channels remain to be selected. [C4 system context](https://c4model.com/diagrams/system-context)

## C4 level 2 — Containers

A C4 container is a runnable application or data store. The Spring Boot API and background processing run in one deployable backend. PostgreSQL hosts transactional records, the outbox, and PostGIS search data. [C4 container diagram](https://c4model.com/diagrams/container)

```mermaid
flowchart LR
  customer["Customer"]
  partner["Venue partner"]
  admin["Platform administrator"]
  razorpay["External system: Razorpay"]
  messages["External system: Messaging provider"]

  subgraph playslot["PlaySlot system boundary"]
    android["Customer app<br/>Native Android / Java"]
    partnerWeb["Partner portal<br/>React / TypeScript"]
    adminWeb["Admin portal<br/>React / TypeScript"]
    backend["Backend application<br/>Java 21 / Spring Boot modular monolith<br/>REST API and background processing"]
    pg[("PostgreSQL / PostGIS<br/>Authoritative records, geo queries and outbox")]
    redis[("Redis<br/>Advisory cache")]
  end

  customer -->|"Uses"| android
  partner -->|"Uses"| partnerWeb
  admin -->|"Uses"| adminWeb
  android -->|"HTTPS REST: discovery, booking and reviews"| backend
  partnerWeb -->|"HTTPS REST: venue operations and revenue"| backend
  adminWeb -->|"HTTPS REST: approvals and exceptions"| backend
  android -->|"Hosted payment checkout"| razorpay
  backend -->|"HTTPS: orders, refunds and verification"| razorpay
  razorpay -->|"HTTPS: signed webhook deliveries"| backend
  backend -->|"SQL: module-owned data and durable work"| pg
  backend -->|"Reads and writes disposable cache entries"| redis
  backend -->|"HTTPS: sends notifications"| messages
```

The customer app follows the native Android baseline. React Native work requires explicit scope. The partner and admin portals are shown as separate client boundaries. Their implementation may share a React codebase and build pipeline. Client UI restrictions complement resource checks enforced by the API.

## Domain boundaries

A venue is a facility. A physical court is the capacity that can be reserved, even when it supports several sports. A slot is a time interval offered for that court. A booking records a customer's or partner's reservation lifecycle. A provider payment and its refund are distinct records with independent retry and reconciliation states.

| Boundary | Owns | Publishes or consumes |
|---|---|---|
| Identity and access | User identities and platform roles | Resolves the caller. Reads venue memberships through the partner module. Each use case enforces resource ownership or venue scope. |
| Venue partnerships | Partner onboarding, verification, approval, and venue membership | Exposes membership and approval queries to venue and booking use cases. |
| Venue catalog | Venues, physical courts, supported sports, location, venue time zone, and operating hours | Publishes catalog changes for discovery and availability. Court retirement coordinates with Booking before it takes effect. |
| Discovery | Search query behavior, PostGIS filters, and disposable search projections | Reads published venue data and availability summaries. Offers distance, sport, price, and availability filters. |
| Availability | Session generation, scheduling rules, and availability projections | Applies venue hours. Maintenance requests use Booking's inventory write path before appearing as blocked intervals. |
| Booking | Holds, booking state, and active court claims for customer bookings, walk-ins, and maintenance | Consumes quotes and verified payment outcomes. Emits booking lifecycle events. |
| Pricing | Rate rules, discount decisions, and quotes | Supplies an immutable price snapshot and its validity window to Booking. Stores money in integer paise. |
| Payments and refunds | Provider orders, payment evidence, webhook receipts, refund operations, and reconciliation status | Publishes verified outcomes to Booking. Consumes eligible cancellation and late-payment reconciliation requests. |
| Notifications | Notification intents, templates, and delivery attempts | Consumes booking and refund outcomes. Uses stable delivery identities and persists retry status. |
| Settlements | Commission calculations, payout records, and reconciliation discrepancies | Consumes payment, refund, and commercial terms. Reconciles expected totals with provider reports. |
| Reviews | Reviews, moderation state, and rating aggregates | Checks completed booking eligibility and enforces one review per eligible booking. |

Cancellation eligibility and timing belong to Booking. Payments executes the refund using the persisted cancellation result and owns its provider outcome. Administrative workflows call the owning modules and record privileged actions. Each module exposes application ports and owns its tables and writes. Domain code has no dependencies on Spring MVC, JPA adapters, Redis, or provider DTOs. Cross-module access uses published ports or events. Shared database transactions are reserved for invariants with an explicit owner.

### Backend packages

The Java feature packages under `com.playslot` are `identity`, `venue`, `catalog`, `search`, `availability`, `booking`, `payment`, `notification`, and `administration`. `venue` owns partner onboarding and membership. `catalog` owns venues, physical courts, sports support, and operating schedules.

Each feature has four layers. `api` contains inbound HTTP adapters, `application` contains use cases and ports, `domain` contains business rules, and `infrastructure` contains persistence, provider, and asynchronous delivery adapters. Publish inbound ports and their exchange types under `application.port.in` and events under `application.event`. Keep outbound ports in `application.port.out`. HTTP adapters call their own feature's inbound ports. Other features may depend on published ports and events. Domain classes depend only on the JDK and their own domain types.

Run `mvn clean verify` in `backend/` to check Java package and dependency boundaries. The ArchUnit tests inspect compiled production classes. Database ownership and transaction behavior require separate integration verification.

### Reservation and payment flow

1. Availability presents candidate sessions and Pricing issues a quote. Booking creates the hold and all physical court claims in one PostgreSQL transaction. Overlapping active claims on the same court conflict across every channel. Adjacent half-open intervals are compatible. The database stores timestamps in UTC and the client presents venue-local times.
2. Payments creates a Razorpay order using a durable operation identity. The provider call occurs outside the inventory transaction. The client uses the order reference to launch checkout.
3. Payments verifies the webhook signature and provider identity, amount, and currency against the expected order. It records the event and corresponding outbox work transactionally. Booking serializes confirmation against expiry on authoritative state. A verified success received after the hold expires enters refund or operational reconciliation and leaves replacement claims intact.
4. Booking applies cancellation rules and releases court claims transactionally when cancellation is granted. Payments submits and reconciles the refund separately. Notifications and settlement projections process durable events with retry-safe handlers.

Operating hour changes and court retirement require checking outstanding claims through Booking. The implementation must specify how the catalog change and inventory guard are coordinated so that a new hold cannot slip through a retirement race. See [ADR 0002](adr/0002-postgresql-court-inventory.md) and [ADR 0003](adr/0003-payment-reconciliation-and-outbox.md).

## Non-functional requirements

| Quality attribute | Requirement or proposed target | Verification |
|---|---|---|
| Inventory integrity | At most one active claim per physical court and overlapping interval, across all booking channels. Holds for consecutive slots succeed or fail as a unit. | PostgreSQL integration tests with independent transactions for contention, maintenance, adjacent intervals, and expiry races. |
| Monetary integrity | Use integer paise and verified provider outcomes. Retries and duplicate deliveries must converge without duplicate booking or refund effects. | Replay provider fixtures and test late success, timeout with unknown outcome, duplicates, and out-of-order callbacks. |
| Availability | Proposed 99.9% monthly. Define member journeys, eligible requests, excluded errors, and the provider-dependency policy before adopting an SLO. | Measure successful API requests and synthetic search-to-hold checks. Track provider health separately. |
| API latency | Proposed p95 of 500 ms for nearby search, 300 ms for availability, and 500 ms for hold creation. The hold target refers to the inventory write path and excludes external checkout. | Measure end-to-end API latency at agreed traffic, data size, and contention, with warm and cold cache scenarios. |
| Security and privacy | TLS in transit, least-privilege runtime access, per-resource authorization, signed webhook verification, and redacted telemetry. | Check cross-venue denial, role boundaries, forged or repeated webhook handling, secret configuration, and audit record coverage. |
| Recovery | Preserve committed work across process restarts through PostgreSQL and the outbox. Confirm RPO, RTO, retention, and restore ownership before launch. | Restore a backup into an isolated environment, replay pending work, and reconcile payment and inventory state. |
| Cache degradation | Keep booking correctness independent of Redis. Bound authoritative fallback reads and shed optional discovery load before exhausting the database connection budget. | Test stale entries and Redis loss under representative demand. Verify booking writes remain correct. |
| Observability | Measure request latency and error rate, DB pool and lock contention, hold expiry backlog, outbox lag, webhook failures, and reconciliation discrepancies. | Exercise representative failures in staging and verify alert routing, redaction, and recovery runbooks. |
| Capacity and cost | Establish launch concurrency, database connection budget, data growth, and cloud spending limits before production sizing. | Load-test realistic peak demand, inspect PostGIS plans and contention, and estimate steady-state and failover costs. |

## Deployment topology

Local development runs PostgreSQL/PostGIS, Redis, and Mailpit through [Docker Compose](../setup/local-infrastructure.md). The following AWS arrangement is proposed for staging and production. It assumes a single region with multiple Availability Zones. Service tiers, region, and costs require approval. [ADR 0004](adr/0004-aws-deployment-topology.md)

```mermaid
flowchart LR
  clients["Android clients and portal users"]
  razorpay["Razorpay"]
  messaging["Messaging provider"]
  actions["GitHub Actions<br/>CI and deployment via OIDC"]
  edge["CloudFront<br/>Portal asset delivery"]
  assets[("Private S3<br/>Portal assets")]
  registry[("ECR<br/>Versioned backend images")]

  subgraph vpc["AWS VPC / at least two Availability Zones"]
    alb["Public subnets<br/>HTTPS Application Load Balancer"]
    app["Private application subnets<br/>ECS Fargate backend tasks"]
    migrate["Private application subnets<br/>One-off Flyway migration task"]
    pg[("Private data subnets<br/>RDS PostgreSQL with PostGIS")]
    redis[("Private data subnets<br/>ElastiCache for Redis OSS")]
    egress["Controlled outbound egress"]
  end

  ops["CloudWatch<br/>Logs, metrics and alarms"]
  secrets["Secrets Manager<br/>Runtime credentials"]

  clients -->|"Loads portal assets over HTTPS"| edge
  edge -->|"Reads assets through OAC"| assets
  clients -->|"Calls API over HTTPS"| alb
  razorpay -->|"Delivers signed webhooks"| alb
  alb -->|"Forwards to healthy tasks"| app
  app -->|"SQL over TLS"| pg
  app -->|"Cache traffic over TLS"| redis
  app -->|"Provider requests"| egress
  egress --> razorpay
  egress --> messaging
  app -->|"Reads scoped secrets"| secrets
  app -->|"Emits telemetry"| ops
  actions -->|"Publishes static assets"| assets
  actions -->|"Pushes backend images"| registry
  actions -->|"Runs migration before rollout"| migrate
  actions -->|"Rolls out verified image"| app
  registry -->|"Supplies image"| app
  registry -->|"Supplies image"| migrate
  migrate -->|"Applies Flyway migrations"| pg
```

Use security groups to permit ingress from the public load balancer to application tasks and from authorized tasks to data services. Assign separate execution and runtime roles where applicable. Scope deployment identity via GitHub OIDC. Run production with at least two backend tasks across zones if the availability target is adopted. Scale replicas within the database connection budget. Concurrent replicas must coordinate expiry and outbox work using database-backed claims. Use a dedicated migration task before the application rollout and backward-compatible schema changes during mixed-version deployment. Verify readiness, rollback or forward-fix paths, and database restores in staging before enabling production traffic. [AWS load balancing](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-load-balancing.html) · [AWS outbound networking](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/networking-outbound.html)

For the class and interaction design and draft HTTP contracts, see [PS-014 low-level design](lld/README.md). The [PS-017 database ERD](database-erd.md) covers the relational schema, constraints, and index plan.

## Architecture decisions

| ADR | Status | Scope |
|---|---|---|
| [0001 — Modular monolith first](adr/0001-modular-monolith.md) | Accepted baseline | Backend deployable, module contracts, and extraction criteria |
| [0002 — PostgreSQL court inventory](adr/0002-postgresql-court-inventory.md) | Accepted baseline | Authoritative inventory and transaction invariants |
| [0003 — Payment reconciliation and transactional outbox](adr/0003-payment-reconciliation-and-outbox.md) | Accepted baseline | Verified outcomes, durable retries, and asynchronous handoffs |
| [0004 — AWS deployment topology](adr/0004-aws-deployment-topology.md) | Proposed | Production network, rollout, and managed services |
| [0005 — Fixed-duration slot grid](adr/0005-fixed-duration-slot-grid.md) | Proposed | Court-level grid, UTC identity, and venue-local effective dates |

## Documentation review

Reviewed against the baseline, reservation rules, engineering workflow, and ADR template. The context and container views agree on actors, clients, and provider boundaries. The deployment view maps the backend, storage, cache, and provider links to the proposed AWS services. The release blockers below require implementation evidence or product decisions.

| Priority | Open item | Required evidence or decision |
|---|---|---|
| High | Court retirement, expiry, and concurrency share physical inventory | Specify the cross-module inventory guard and prove contention, retirement races, and late-payment cases with PostgreSQL integration tests. |
| High | Verified payments can wait in the outbox near hold expiry | Define how a verified payment recorded before expiry is handled if Booking receives it after expiry. Preserve existing replacement claims and verify customer-visible reconciliation. |
| High | Launch SLOs and recovery commitments are unconfirmed | Approve definitions, traffic assumptions, RPO/RTO, and the on-call owner. Run load, failover, and restore exercises. |
| Medium | Provider channels and AWS sizing remain open | Select a messaging provider and validate notification retry support. Confirm region, PostGIS extension versions, network and availability tiers, and cost before provisioning. |
