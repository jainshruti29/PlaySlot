# PlaySlot engineering instructions

PlaySlot is a marketplace for nearby sports venue discovery and court bookings. Customers find sessions, reserve and pay. Venue partners manage physical courts, prices and availability. Platform administrators manage approvals and operational exceptions.

Use the [project baseline](docs/PROJECT-CONTEXT.md) and applicable decisions under [architecture](docs/architecture/adr/) when designing changes. Implement the backend as a Java 21 and Spring Boot modular monolith with hexagonal module boundaries. Each module owns its rules and writes. Keep provider, storage and HTTP adapters outside domain logic.

Use PostgreSQL as booking authority. Enforce the physical court inventory invariant at the database layer across all reservation channels. Store money as exact integer paise and times in UTC with venue-local presentation. Apply schema changes with Flyway. Keep access scoped by role, ownership and venue membership. Verify payment outcomes server-side, persist retry-safe operation identities, and exclude secrets and sensitive customer data from logs.

Choose relevant skills from the [catalogue](docs/SKILLS-CATALOG.md). Use the [engineering workflow](docs/ENGINEERING-WORKFLOW.md) for changes and report behavioral verification and remaining uncertainty.

For local Codex sessions, follow the [workspace and approval workflow](docs/setup/codex.md). Use the project root as the workspace and request approval for the specific operation when managed permissions block an authorized step.

After completing and verifying each task that changes repository files, create a local Git commit containing the changes for that task. Include the task ID when available, preserve unrelated work, and report the commit ID. Push only with explicit authorization.
