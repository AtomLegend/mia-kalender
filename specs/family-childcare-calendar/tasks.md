# Family Childcare Calendar Tasks

## Implementation

- [x] T-1 | Build and database setup | AC-5
- [x] T-2 | Accounts, invitations and sessions | AC-1
- [x] T-3 | Schedule and recurrence | AC-3, AC-4
- [x] T-4 | Mobile agenda, month view and editor | AC-1, AC-2
- [x] T-5 | CI, image and deployment configuration | AC-5

## Testing

- AC-1, AC-3, AC-4 | `./gradlew --no-daemon check bootJar` | Passed 9 Kotlin tests against temporary PostgreSQL 17, including invitation redemption, session expiry and revocation, recurrence exceptions, overlaps, and stale writes.
- AC-2 | `npm --prefix frontend run check` and `npm --prefix frontend run build` | Passed TypeScript checking, 2 date tests, and the production build.
- AC-1, AC-2, AC-3 | `npm --prefix frontend run e2e` | Passed one Pixel 7-sized Chromium flow against the production jar. The flow verified QR-link redemption, same-tab invitation handling, an occurrence edit, and both schedule views.
- AC-1 | Operator CLI smoke test | Confirmed invitation output includes a tappable link and a terminal QR code.
- AC-5 | Spring Boot and PostgreSQL restart | Verified that the browser session and saved shifts persisted after both native processes restarted.
- AC-5 | `docker-compose config --quiet` for both Compose files, `actionlint`, and `bash -n deploy/release.sh` | Passed configuration and syntax validation.

## Independent verification

- Separate Codex reviewer on 2026-12-04 reviewed AC-1 through AC-5 and reran the frontend check and shell syntax validation. Two findings were fixed and rechecked. Same-tab invitation links now clear the fragment and open the confirmation screen. Future series edits now replace the selected occurrence's existing override.
- AC-1 through AC-4 | Passed source and automated runtime checks. Physical QR scanning remains pending until the app is reachable from a phone.
- AC-5 | Pending runtime verification of Docker, remote GitHub Actions, GHCR publication, and HTTPS deployment. This machine had no Docker engine and no target server was configured.
