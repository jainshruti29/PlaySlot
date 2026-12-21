# QA environment

## Read-only preflight

Windows x64 build 26200, Java 21.0.12.1, Node 24.24.0 and Git 2.56.0.windows.4 were observed. Maven, npm and Docker did not resolve in this shell. Confirm existing Maven/npm locations and the WSL Docker route before requesting installs. Git baseline `9d86215` was clean and synchronized before branching. Service startup, port ownership, and browser availability remain unverified in this cycle.

## Isolation design

Use a uniquely named Compose project, separate ignored environment file, dedicated local media directory and non-default loopback ports. Inspect port availability before provisioning. Use the repository's PostgreSQL 17/PostGIS 3.5, Redis 7.4 and Mailpit images. The checked Compose file has persistent project-scoped volumes and service health checks. For the Maven CI profile, create a separate empty fixture database named `playslot_ci` from `template0`, plus an isolated Mailpit inbox. Use synthetic accounts, generated per-run credentials, fake payment adapters and local file storage. No shared volumes, production endpoints or real providers. [Infrastructure](../setup/local-infrastructure.md) · [CI fixture definitions](../../.github/workflows/ci.yml)

Record commit, tool and image versions, service identifiers, endpoint ownership and sanitized readiness results. Confirm `PostGIS_Version()`, Redis PING, Mailpit readiness and health from the same host route the tests will use. Save redacted evidence outside tracked source. Stop only the exact QA services created for the run and record cleanup. No startup, installation or system configuration change was performed during QA-000.

QA-010 used the existing Windows Java, Maven wrapper distribution, installed frontend dependencies and WSL Docker. The temporary PostGIS and Mailpit services used disposable data and direct WSL fixture connections. The separate upgrade test provisioned its own PostGIS Testcontainer. Maven tests confirmed database migrations and Mailpit delivery. The runner stopped its PostgreSQL and Mailpit fixtures at exit. Redis infrastructure, browser profiles and any external providers remain outside the QA-010 environment check. [Executed commands and results](TEST_EXECUTION_REPORT.md#qa-010-build-migration-and-api-contract-checks)
