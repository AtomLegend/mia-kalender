# Every-Two-Weeks Shifts Tasks

- [x] Add interval migration and backend support. AC-1 through AC-4.
- [x] Add the recurrence selector and calendar labels. AC-1 and AC-4.
- [x] Run migration, Kotlin, frontend and mobile browser checks.
- [x] Record independent verification.

## Verification evidence

- AC-1 through AC-4. `./gradlew --offline --no-daemon check` passed 13 tests against disposable PostgreSQL 17. This covered upgrading V1 data, inclusive end dates, Zurich daylight-saving transitions, exceptions, future edits and cancellations, and the 12-week overlap window.
- AC-1 and AC-4. `npm --prefix frontend run check` passed TypeScript checks and two frontend tests. The production frontend build succeeded.
- AC-1 and AC-4. Playwright passed against the image built and started in an isolated Docker Compose project. It created a two-week shift, verified the start and 14-day occurrences and the skipped week, and checked the recurrence label in month view.
- Separate Codex reviewer verified AC-1 through AC-4 in the working tree, reran the frontend checks, and found no acceptance blockers. The reviewer flagged downgrade compatibility, which is documented in the deployment runbook.
