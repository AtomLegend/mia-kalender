# Admin Account and Invitations Implementation Plan

The requester approved specification v1 and the runtime upgrade in chat on 2026-12-08. “Implement the plan” approved the technical plan.

1. Upgrade Spring Boot to 4.2.0, keep Java 21, and preserve the family HTTP API. Add a Flyway migration for admin credentials, sessions, and attempt limits. Clear legacy serialized family sessions during migration. AC-5.
2. Add a singleton admin, an interactive password CLI, an independent cookie and admin security chain, CSRF protection, short session expiry, trusted-proxy rate limits, and administrative event logging. AC-1 and AC-4.
3. Authorize the admin API to list members and active session estimates, create accounts, issue QR invitations, and revoke access. AC-2 through AC-4.
4. Add the German admin UI and document deployment, bootstrap, and rollback. AC-1 through AC-5.
5. Run the backend and frontend suites, Docker Playwright flow, and independent verification. Record results in tasks.md.
