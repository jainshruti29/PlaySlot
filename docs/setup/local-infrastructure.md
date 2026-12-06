# PlaySlot local infrastructure

From the repository root, copy `.env.example` to `.env` and set unique local values for `POSTGRES_PASSWORD` and `REDIS_PASSWORD`. Git ignores `.env`. On Windows with Docker Engine inside WSL, run Compose from this repository folder in Ubuntu, or prefix the commands with `wsl -d Ubuntu-24.04 -u root --` in PowerShell.

```sh
docker compose up -d --wait --wait-timeout 120
docker compose ps
```

| Service | Local endpoint | Readiness check |
|---|---|---|
| PostgreSQL with PostGIS | `127.0.0.1:5432` | Authenticated TCP query for `PostGIS_Version()` |
| Redis | `127.0.0.1:6379` | Authenticated `PING` returns `PONG` |
| Mailpit SMTP | `127.0.0.1:1025` | Mailpit readiness probe |
| Mailpit inbox | `http://127.0.0.1:8025` | Mailpit readiness probe |

Override conflicting host ports in `.env`. Applications on the Compose network use the service names `postgres`, `redis`, and `mailpit` and the container ports listed above, regardless of host port overrides. Mailpit accepts local test email without SMTP authentication. Host ports bind to loopback.

Use `docker compose down` to remove the containers while retaining the named data volumes. PostgreSQL applies its database, user, and password settings only when initializing a new volume. Changing those values in `.env` alone does not update an existing database. Redis stores its append-only log and Mailpit stores its inbox in separate named volumes.

## Backend database migrations

Starting the backend applies the versioned Flyway scripts in `backend/src/main/resources/db/migration/`. V1 enables PostGIS and `btree_gist` in `public`. V2 creates the module schemas from the [database design](../architecture/database-erd.md). Flyway keeps history in `flyway.flyway_schema_history`, so it can migrate a fresh Compose database whose `public` schema already contains PostGIS. Hibernate validates mapped schemas and Flyway owns schema changes.

The database server must have both extension packages available. For managed environments, provision them in `public` with an authorized database role if the migration role cannot install them. Run migrations with a role permitted to create and manage the module schemas. Spring Boot accepts separate Flyway credentials through `SPRING_FLYWAY_USER` and `SPRING_FLYWAY_PASSWORD`. If a dedicated deployment task applies migrations, set `SPRING_FLYWAY_ENABLED=false` on the serving instances after migration succeeds. Hibernate validation stays enabled. Supply credentials through the environment or an approved secret store. Leave automatic baselining off and keep applied scripts immutable.

## Customer notification testing (PS-086)

The customer notification worker sends registration, booking confirmation,
cancellation and successful refund emails through the configured SMTP
server. In local development Mailpit captures SMTP messages in its inbox
at `http://127.0.0.1:8025`. [Mailpit SMTP documentation](https://mailpit.axllent.org/docs/usage/sending-messages/)

A new account and its welcome delivery commit together. The published
booking and payment feed queues the other delivery records. Each source
event, recipient, template and channel has a unique delivery record.
Workers lease pending records, retry temporary failures for up to five
delivery attempts and retain terminal outcomes. A confirmation that has
already been superseded by cancellation is skipped when claimed. SMTP
can accept a message before a worker has recorded its acknowledgement,
which can result in repeat delivery after a crash.

Override plain-text subject and body using
`playslot.notification.templates.<template>.<subject-or-body>`.
Template names are `registration`, `booking-confirmation`,
`cancellation`, and `refund`. Booking templates support
`{bookingId}`, `{venue}` and `{startsAt}`, with the start rendered
in the venue time zone. Refunds also support `{amount}`. Registration
uses fixed text. New template values are validated at startup.

Set `PLAYSLOT_NOTIFICATION_SCHEDULING_ENABLED=false` to pause delivery.
The optional SMS adapter uses a configured HTTPS relay, a bearer token
and the delivery UUID in `Idempotency-Key`. Enable it with
`PLAYSLOT_NOTIFICATION_SMS_ENABLED=true` and set
`PLAYSLOT_NOTIFICATION_SMS_URL` and `PLAYSLOT_NOTIFICATION_SMS_TOKEN`
through deployment configuration. The relay accepts JSON fields `to`
and `body` and acknowledges accepted deliveries with an HTTP 2xx
response. Current customer events queue email. SMS delivery requires a
verified phone recipient and an opt-in flow.

## Customer notification worker (PS-087)

The worker claims one committed delivery at a time using
`FOR UPDATE SKIP LOCKED` and a three-minute lease. Each poll processes up
to eight deliveries. The claim commits before the provider call, and the
acknowledgement uses the lease token in a separate database statement.
An expired claim can be recovered by another worker. Stale acknowledgements
leave the new claim intact. Dispatch rejects an ambient database transaction.

Temporary failures use delays of one, two, four and eight minutes
before the fifth attempt. Terminal failures remain in
`notification.customer_deliveries`. The source-event idempotency key
prevents duplicate queue entries, while the stable delivery UUID is sent
to the SMS relay as its idempotency key. See the SMTP crash behaviour above.

Micrometer records `playslot.notification.deliveries` by `channel`,
`outcome` and `reason`. Count `outcome=FAILED` for terminal failures and
`outcome=PENDING` for retries. The worker increments these outcomes only
after it records the result. The `playslot.notification.worker.errors`
counter identifies claim, acknowledgement and stale-lease failures by
phase. Logs use delivery IDs and reason codes.
