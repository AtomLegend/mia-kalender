# Admin Calendar History and Session Activity Tasks

## Implementation

- [x] T-1 | Flyway migration, history repository, and transactional shift and vacation recording | AC-1, AC-2.
- [x] T-2 | Administrator-only history summaries and details with before-and-after UI | AC-2, AC-3.
- [x] T-3 | Authenticated activity reports, optional device labels, and per-session and account-level last seen | AC-4 through AC-6.
- [x] T-4 | Preserve history in compatible backup restores and document behavior | AC-3, AC-6.

## Testing

- [x] AC-1 and AC-2 | Gradle and PostgreSQL checks passed (29 tests). Coverage includes persisted changes, recurrence cutovers and cancellations, and no-op and stale-write behavior.
- [x] AC-3 | Admin authorization and cursor pagination tests passed. Phone-sized Playwright verified an edited vacation's actor and old and new title. The signed Docker recovery drill restored a history record into a fresh V7 installation.
- [x] AC-4 through AC-6 | PostgreSQL integration tests passed for migration defaults, CSRF, invalid and updated labels, multiple sessions, and revocation. TypeScript and six frontend tests passed. Playwright confirmed the reported Samsung model, session activity and expiry, and account last seen after revocation.

## Independent verification

- [x] The separate native Codex reviewer examined the working tree against AC-1 through AC-6 on 2026-12-15, independently ran TypeScript, six frontend tests, and `git diff --check`, and rechecked the recurrence no-op and visibility fixes. Non-string device labels were hardened after review and covered by the passing PostgreSQL suite.
- [x] Compatible backup recovery passed locally. The recovery test used the same schema version on both installations, following the existing archive compatibility requirement.
