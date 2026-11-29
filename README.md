# PlaySlot

PlaySlot is a sports venue discovery and court booking platform. Customers can find nearby venues, check session availability, reserve courts, pay, cancel eligible bookings, and review completed sessions. Venue partners can manage facilities, schedules, pricing, and revenue. Platform administrators handle approvals and operational exceptions.

## Business objectives

- Help customers find and book a suitable court by sport, location, time, and price.
- Keep court availability consistent across online bookings, walk-ins, and maintenance.
- Give venue partners visibility into bookings, payments, and payouts.

## Technology overview

The [project baseline](docs/PROJECT-CONTEXT.md) describes a Java and Spring Boot modular monolith built with Maven. Planned integrations include PostgreSQL with PostGIS, Flyway, Redis, and Razorpay. React and TypeScript support partner and admin web portals. See the baseline for client scope and [architecture decisions](docs/architecture/adr/) for decisions as they are recorded.

## Repository structure

| Path | Purpose |
|---|---|
| `AGENTS.md` | Project-wide engineering instructions |
| `.agents/skills/` | PlaySlot Codex skills |
| `.github/` | GitHub contribution templates |
| `docs/` | Project baseline, engineering workflow, architecture, and setup |

## Development setup

See the [environment check](docs/setup/environment-check.md) for prerequisite findings. Build and run commands will be added when application modules and their manifests are available. Docker and WSL setup is deferred.

## Git workflow

Use short-lived branches from `main`, link work to a PlaySlot task, and open a pull request for review and squash merging. See [CONTRIBUTING.md](CONTRIBUTING.md) for conventions and verification expectations.

## Project status

The repository is in engineering setup. Application modules and build configuration are pending.
