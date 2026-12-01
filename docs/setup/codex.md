# PS-008 Codex workspace setup

Open the PlaySlot repository folder in the Codex desktop app as a local project. The Windows installation exposes `codex-cli 0.171.0-alpha.13.2`. Run `codex --version` and `codex --help` from a normal terminal to inspect the installed CLI. The root `AGENTS.md` defines project-wide engineering rules, and the skills catalog identifies workflows to invoke for specific tasks. Use nested `AGENTS.md` files only when a module needs additional guidance. [Codex repository instructions](https://developers.openai.com/codex/guides/agents-md)

## Workspace and approvals

The current desktop session has managed workspace-write access. Normal project files can be read and edited. Writes outside the repository, network access, and protected paths such as `.git`, `.agents`, `.codex`, and `.aws` are restricted by the managed policy. Project settings are subject to the effective policy. Keep the current profile and approve individual commands only when the task requires an operation that the sandbox blocks, such as a dependency download or a Git metadata write. External publication requires explicit task authorization. [Codex security](https://developers.openai.com/codex/security)

For a standalone CLI session, start in the PlaySlot root with writable workspace access and approvals on request:

```powershell
codex --cd . --sandbox workspace-write --ask-for-approval on-request
```

Use `--sandbox read-only` for an inspection-only session. Keep network access off by default and avoid adding extra writable directories. If persistent standalone CLI defaults are needed and project policy permits them, use the following in a reviewed `.codex/config.toml` in the trusted PlaySlot project. The current managed desktop session already provides the intended baseline, so no project or user Codex config change is required. [Codex configuration reference](https://developers.openai.com/codex/config-reference)

```toml
sandbox_mode = "workspace-write"
approval_policy = "on-request"

[sandbox_workspace_write]
network_access = false
```

## Inspect, edit, and test

1. Open the repository root, inspect `git status --short`, and read `AGENTS.md` and the relevant project docs before editing. Use a skill from the [catalogue](../SKILLS-CATALOG.md) if it applies.
2. Make the change inside the workspace and inspect the diff. Preserve work already in progress and keep test credentials, tokens, and authentication files out of repository content, chat, and command output.
3. Run the affected checks from the appropriate module once manifests exist. For backend changes, use `./mvnw.cmd test` in Windows PowerShell or `./mvnw test` on Linux when the wrapper is present, or `mvn test` when a POM exists and Maven is on PATH. For frontend changes, use the scripts declared in `package.json` with installed dependencies. Request narrowly scoped approval if required downloads are blocked.
4. Report the commands run and any checks still pending. This checkout has no application manifests, so PS-008 uses a local Java 21 smoke test to verify shell test execution. Application builds and integration tests remain pending. Docker and WSL are deferred.
