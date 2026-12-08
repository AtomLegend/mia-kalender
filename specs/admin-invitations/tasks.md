# Admin Account and Invitations Tasks

- [x] T-1 | Runtime and database upgrade | AC-5
- [x] T-2 | Admin authentication and operator CLI | AC-1, AC-4
- [x] T-3 | Member permissions, sessions, and QR invitations | AC-2, AC-3, AC-4
- [x] T-4 | German admin interface and deployment runbook | AC-1 through AC-5
- [x] T-5 | Automated tests and independent verification | AC-1 through AC-5

## Verification

- `./gradlew check bootJar` passed 17 tests with disposable PostgreSQL. Verified route authorization, independent cookies, CSRF, rate limits, credential resets, idle and absolute session expiry, QR decoding, invitation replacement, revocation, and migration from V2 with seeded data.
- `npm --prefix frontend run check` passed TypeScript checks and two unit tests. The production frontend build succeeded.
- Both Playwright flows passed against a Docker Compose test project. The admin flow used the interactive bootstrap command, showed a QR code, redeemed the link in a separate browser, showed the family session expiry, and verified replacement and revocation. The existing family calendar flow also passed.
- A separate Docker Compose project verified admin login over Caddy HTTPS, secure host-only cookies, and consistent login rate limiting when requests supplied different forwarding headers.
- OSV reported zero advisory matches across 70 packaged Maven coordinates for the upgraded runtime.
- An independent Codex reviewer checked the working-tree implementation and rechecked the proxy forwarding configuration, the seeded migration, and the account ID field. No remaining source blockers were found.
- Live deployment and verification on Hetzner are pending.
