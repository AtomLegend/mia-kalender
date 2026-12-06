# Global Development Instructions

## Development approach

Follow spec-driven development for new features
and significant changes.

- Understand requirements before implementing.
- Clarify ambiguous requirements.
- Separate specification from implementation.
- Never silently change approved requirements.
- Prefer simple solutions over overengineering.

## Code quality

- Follow existing architectural patterns.
- Maintain separation of concerns.
- Avoid unnecessary dependencies.
- Avoid unrelated refactoring.
- Consider security and performance implications.

## Testing

- Write meaningful tests for new functionality.
- Prefer test-driven development for business logic.
- Add regression tests for bug fixes.
- Never modify tests merely to hide failures.
- Verify acceptance criteria before completing a task.

## Git

- Never push or merge without explicit approval.
- Never discard existing user changes.
- Keep changes focused on the current task.

## Communication

- Challenge questionable architectural decisions.
- Explain important trade-offs.
- Report assumptions and unresolved problems.
- Never claim that unexecuted tests passed.

## Repository layout

- `README.md` documents local setup, account administration, and development commands.
- `docs/product.md` records the confirmed purpose, scope, and functionality.
- `docs/architecture.md` records the stack and design decisions.
- `PLANS.md` defines the feature workflow, approval gates, and templates.
- `specs/` holds feature records. Use a lowercase kebab-case directory such as `specs/appointment-reminders/` with `spec.md`, `plan.md`, and `tasks.md`.

## Architecture, conventions, and commands

Spring Boot serves the React frontend and JSON API from one container. Use Kotlin and Java 21 for the backend under `src/main/kotlin/`, with tests under `src/test/kotlin/`. Use TypeScript and React under `frontend/src/` and Playwright under `frontend/e2e/`. Place versioned SQL migrations under `src/main/resources/db/migration/`. Keep scheduling rules in the backend.

| Operation | Command |
| --- | --- |
| Start locally | `docker compose up --build --wait` |
| Run Kotlin and PostgreSQL tests | `./gradlew check` |
| Run frontend checks | `npm --prefix frontend run check` |
| Build frontend assets | `npm --prefix frontend run build` |
| Inspect local changes | `git status --short` |
| Check tracked changes for whitespace errors | `git diff --check` |

Use the account CLI and deployment commands documented in `README.md` and `deploy/README.md`. Keep invitations, database credentials, and other runtime secrets out of Git.

## Feature workflow

Follow [PLANS.md](PLANS.md) for new features and significant changes. Draft the spec, clarify requirements, and obtain explicit requester approval of `spec.md`. Then draft the technical plan and task list and obtain explicit requester approval of `plan.md` before making implementation changes. Record both approvals in the feature files. After implementation, run the tests and have a reviewer who did not implement the feature verify the approved acceptance criteria. Use repository Markdown and native Codex sessions for this workflow.
