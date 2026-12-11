# One-Click Deployment Implementation Plan

## Approved specification

[Specification v1](spec.md), approved by the requester on 2026-12-11.

## Technical approach

Use the workflow dispatch commit for both the repository checkout and the GHCR tag lookup. Keep the workflow limited to `main` and the production environment. Resolve the commit tag to a validated SHA-256 digest before connecting to Hetzner. Report inspection failures with the selected commit and tell the owner to check CI publication and GHCR access. Keep the existing verified SSH host key and image digest checks. [GitHub workflow dispatch documentation](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#workflow_dispatch)

Remove the admin enable setting from Spring Boot and both Compose configurations. Register the admin page and security chain on every app startup. Keep the existing HTTPS or local-loopback validation, admin credentials, cookies, session handling, rate limits, and CSRF protections. The admin bootstrap command still prompts for a password on fresh installations.

## Implementation steps

1. Remove the workflow inputs and pass the run SHA to the image lookup in `.github/workflows/deploy.yml`. Pass only the validated image digest to the release script. AC-1, AC-2.
2. Remove the admin enable property and conditional branches from `AdminWeb.kt`, `application.yml`, and the local and production Compose files. Replace the integration test's enable setting with a legacy disabled setting to verify that it has no effect. Exercise the signed-out page, CSRF endpoint, and protected admin operations with the existing integration tests. AC-3.
3. Remove the admin mode from `deploy/release.sh` and run the existing admin page and CSRF endpoint probes for every candidate release. Keep database backups and the previous-image recovery path. Update `deploy/README.md` for the new GitHub flow and the one-time password setup. AC-4, AC-5.

## Verification

- AC-1 and AC-2 | Run `actionlint` and simulate successful and failed manifest inspection. Verify that the selected run SHA is used, the digest reaches the SSH command, and a missing or invalid manifest prevents SSH.
- AC-3 | Run `./gradlew check` with disposable PostgreSQL and run the existing Playwright admin flow against a disposable Docker Compose stack.
- AC-4 and AC-5 | Run `bash -n deploy/release.sh` and validate both Compose files with disposable interpolation values. Simulate a healthy release and an unavailable admin endpoint. Verify that an old `.env` is preserved, backup occurs, and failed probes leave the previous image selected.
- Have a reviewer who did not implement the change check the evidence against AC-1 through AC-5. Record live GitHub and Hetzner verification as pending until an authorized production deployment.

## Risks and recovery

A dispatch made before CI publishes the image fails with no server changes. The owner can start a new run after CI publishes. Rollback can restore a pre-change image, which may still use its original conditional admin behavior. The schema and password records need no migration.

## Plan approval

- Status | Approved by the requester on 2026-12-11
- Version | 1
- Evidence | "i approve"
