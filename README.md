# PlaySlot

PlaySlot is a sports venue discovery and court booking platform. Customers can find nearby venues, check session availability, reserve courts, pay, cancel eligible bookings, and review completed sessions. Venue partners can manage facilities, schedules, pricing, and revenue. Platform administrators handle approvals and operational exceptions.

## Business objectives

- Help customers find and book a suitable court by sport, location, time, and price.
- Keep court availability consistent across online bookings, walk-ins, and maintenance.
- Give venue partners visibility into bookings, payments, and payouts.

## Technology overview

The [project baseline](docs/PROJECT-CONTEXT.md) describes a Java and Spring Boot modular monolith built with Maven. Planned integrations include PostgreSQL with PostGIS, Flyway, Redis, and Razorpay. React and TypeScript support partner and admin web portals. See the [architecture guide](docs/architecture/README.md) for system diagrams, domain boundaries, deployment, and decisions.

## Repository structure

| Path | Purpose |
|---|---|
| `AGENTS.md` | Project-wide engineering instructions |
| `.agents/skills/` | PlaySlot Codex skills |
| `.github/` | GitHub Actions CI and contribution templates |
| `backend/` | Java 21 Spring Boot application |
| `frontend/` | React and TypeScript partner portal |
| `docs/` | Project baseline, engineering workflow, architecture, and setup |
| `compose.yaml`, `scripts/local.mjs` | Local infrastructure and setup checks |

## Quick start

Install a Java 21 JDK, Maven, Node.js 24 LTS with npm, Git, and a running Docker Engine with Docker Compose. Make the development tools available on your terminal's PATH and set `JAVA_HOME` to your Java 21 JDK. Use the same commands from the repository root on Windows PowerShell, macOS, or Linux:

```sh
node scripts/local.mjs setup
node scripts/local.mjs verify
```

`setup` checks the prerequisites and ports, creates an ignored `.env` with random local passwords if needed, and starts PostgreSQL with PostGIS, Redis, and Mailpit. It preserves existing `.env` values and named data volumes. `verify` checks service health and host connectivity without starting or changing the stack. On Windows the script uses a working native Docker CLI when available, or falls back to Docker under `Ubuntu-24.04` on WSL 2.

The default loopback ports are `5432` for PostgreSQL, `6379` for Redis, and `1025` for SMTP. Open the Mailpit inbox at `http://127.0.0.1:8025`. If a port is occupied, change its corresponding setting in `.env` and rerun setup. See [local infrastructure](docs/setup/local-infrastructure.md) for the settings and manual Compose commands. Use `docker compose down` to stop the stack and retain local data. On the WSL setup, prefix this with `wsl -d Ubuntu-24.04 -u root --` from PowerShell.

Build and verify the backend from `backend/` with `mvn clean verify`. The standard test suite runs without Docker. To start the backend against local PostgreSQL, provide `POSTGRES_PASSWORD` from your ignored `.env` as a process environment variable. Export `POSTGRES_DB`, `POSTGRES_USER`, and `POSTGRES_PORT` if you changed their defaults. Set `SERVER_PORT=8082` to match the frontend proxy and supply `PLAYSLOT_JWT_SECRET_BASE64` before running `mvn spring-boot:run`. Check `http://127.0.0.1:8082/actuator/health` for readiness.

Generate a local signing key in the shell that will start the backend. In PowerShell use `$env:PLAYSLOT_JWT_SECRET_BASE64 = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))`. In Bash use `export PLAYSLOT_JWT_SECRET_BASE64="$(openssl rand -base64 32)"`. Each command generates a new key. Keep the deployed key stable in your secret manager and use a separate key for each environment.

Email verification and password reset send codes to the local Mailpit service on port 1025 by default. Open [Mailpit](http://127.0.0.1:8025/) to read messages and submit their codes through the [identity API](docs/architecture/lld/identity.md#email-verification-and-recovery). Set `PLAYSLOT_SMTP_PORT` if you changed the published SMTP port. The `ci-migrations` profile also needs a disposable Mailpit instance with `PLAYSLOT_CI_MAILPIT_URL` pointing to its HTTP endpoint.

Venue photos use ignored `.venue-photos/` storage relative to the backend working directory by default. Set `PLAYSLOT_MEDIA_LOCAL_DIRECTORY` to choose another directory. In production set `PLAYSLOT_MEDIA_STORAGE=s3` and `PLAYSLOT_MEDIA_BUCKET`. Configure the AWS region and workload role through the SDK provider chain and keep the bucket private. See the [photo endpoints and limits](docs/architecture/lld/venue.md#venue-photos).

### Frontend

From the repository root, run:

```sh
cd frontend
npm ci
npm run dev
```

Open `http://127.0.0.1:5173`. The partner portal shell runs on its own. For live API access, start the backend using the instructions above. The connection indicator uses `/actuator/health` and offers a retry when the backend is unavailable.

The development defaults proxy `/api/v1` and `/actuator/health` to `http://127.0.0.1:8082`. Copy `frontend/.env.example` to `frontend/.env.local` for overrides. Set `BACKEND_PROXY_TARGET` to match the running backend. For deployment, set `VITE_API_BASE_URL` and optional `VITE_HEALTH_URL` at build time. Relative URLs use the portal origin. Absolute URLs need the API server to allow the portal origin. Keep secrets out of `VITE_` variables because Vite exposes them to the browser.

Run `npm test`, `npm run lint`, `npm run format:check`, and `npm run build` from `frontend/`. `npm run preview` serves `dist/`. Configure static hosting to fall back to `index.html` for portal routes while routing API and health requests separately.

Open `/register` to create an account, then sign in at `/login`. The account page offers email verification, and `/recover` starts password recovery. Read local verification and recovery codes in Mailpit while running the backend and frontend. Browser sessions live in tab memory, so reloading the page requires signing in again.

Open **Venues** after signing in to apply for venue partner access. After approval, select **Check approval again**. The workspace lets approved partners create a draft, configure amenities and courts, upload photos, set operating hours, and submit the venue for independent review. Publish the venue after approval and after adding an active resource.

## Git workflow

Use short-lived branches from `main`, link work to a PlaySlot task, and open a pull request for review and squash merging. See [CONTRIBUTING.md](CONTRIBUTING.md) for conventions and verification expectations.

Commit each completed task after verification. Include its task ID when available.

The [CI workflow](.github/workflows/ci.yml) runs on pull requests and pushes to `main`. It builds and tests both modules, checks frontend lint and formatting, verifies Flyway against an empty PostgreSQL database, and scans Maven and npm dependencies for known vulnerabilities. It has no deployment jobs.

The [MVP master test plan](docs/MASTER-TEST-PLAN.md) maps requirements to test evidence and tracks open launch risks.

## Project status

The project has local infrastructure, a modular Spring Boot backend with Flyway and shared API conventions, and a React partner portal with a typed API client. The portal verifies connectivity through the backend health endpoint. The [low-level design](docs/architecture/lld/README.md) and [database ERD](docs/architecture/database-erd.md) describe the feature work ahead. CI covers both builds, migrations, and dependency checks.
