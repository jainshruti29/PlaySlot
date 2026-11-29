# Contributing to PlaySlot

## Branches and commits

Follow GitHub Flow. Start from current `main`, make a focused change on a short-lived branch, and open a pull request into `main`. Squash merge when the change is ready, then remove the merged branch.

Use `<type>/ps-<number>-<summary>` for branches, for example `chore/ps-005-git-setup`. Use Conventional Commits for commit subjects and squash merge titles, for example `chore: initialize PlaySlot repository (PS-005)`. Include the PlaySlot task ID in the PR title or description and link the corresponding issue if one exists.

## Pull requests and review

- Describe the user or engineering outcome, the scope, and verification results. Call out any API, schema, configuration, rollout, or recovery impact.
- Review the diff before opening the PR. Check behavior through the affected entry point and review compatibility with existing callers and data. Record checks you could not run.
- Review findings should identify evidence, impact, and a practical fix. Resolve review conversations before merge. Solo contributors should perform and record a self-review.
- Track mandatory approvals and required CI checks as future governance tasks. Enable them when a second reviewer and stable CI workflows are available, respectively.

See the [engineering workflow](docs/ENGINEERING-WORKFLOW.md) for project-specific validation.

## Security

- Keep secrets in local ignored configuration or an approved secret store. Use placeholders in committed examples and test fixtures.
- Review the staged diff for credentials, sensitive customer information, and machine-local configuration. Keep evidence and logs in PRs free of sensitive data.
- Report suspected exposure privately. Revoke or rotate exposed credentials promptly and coordinate any repository history remediation with maintainers.
