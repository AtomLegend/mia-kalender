# Family Childcare Calendar Implementation Plan

## Approvals

Specification draft v2 was approved in chat on 2026-12-04. The request “Implement the plan” approved the replacement technical plan in the same conversation.

## Implementation

1. Set up the Kotlin Spring Boot and React TypeScript build, PostgreSQL migrations and Docker packaging.
2. Implement operator account creation, QR invitations, session login, logout and revocation. Cover AC-1.
3. Implement occurrence reads and transactional changes, including recurrence, exceptions, revision checks and overlap confirmation. Cover AC-3 and AC-4.
4. Build mobile agenda, month calendar, login and editing flows. Cover AC-1 through AC-4.
5. Configure CI, image publication and manual SSH deployment with backup and rollback instructions. Cover AC-5.

## Verification

Run `./gradlew check`, `npm --prefix frontend run check`, `npm --prefix frontend run build` and the Compose/Playwright workflow. Independently review the acceptance criteria and record remaining checks in tasks.md.
