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
