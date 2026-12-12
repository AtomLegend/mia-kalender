# QR Session Renewal Tasks

- [x] Implement the approved behavior.
- [x] Gradle and PostgreSQL tests passed for the 21-day boundary, wrong-account and unused-token handling, CSRF, old-cookie invalidation, and unchanged expiry on a second device. Playwright renewed a signed-in browser by scanning an admin-issued QR and confirming.
- [x] Independent Codex source review verified same-account authorization, access-version checks, CSRF protection, and device-session rotation.
