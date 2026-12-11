# One-Click Deployment Specification

## Purpose and scope

The owner starts a production deployment from the GitHub Actions UI without entering a commit SHA or choosing an admin setting. The app always provides the admin sign-in page. Admin authentication and the HTTPS requirements for production continue to apply.

## Acceptance criteria

- AC-1. Selecting **Run workflow** on `main` requires no commit or admin input. The workflow selects the `main` commit associated with that run and deploys its CI-published image by immutable digest.
- AC-2. If the selected commit has no published image, the workflow stops before changing the server and tells the owner to wait for CI to publish that commit. It does not deploy a different commit automatically.
- AC-3. The admin sign-in page and API are available on every new release. Existing `ADMIN_ENABLED` values in deployment files have no effect. The existing administrator username and password stay valid, and protected actions continue to require an authenticated admin session and applicable CSRF checks.
- AC-4. A deployment verifies that the admin page and its sign-in API respond before reporting success. Existing database backups and rollback handling continue to apply.
- AC-5. Existing installations need no edits to production environment files or manual server commands to deploy the change.

## Evidence and assumptions

- Evidence | [CI](../../.github/workflows/ci.yml) publishes the tested image under the commit SHA. The [deploy workflow](../../.github/workflows/deploy.yml) currently asks the owner for that SHA and passes an admin setting to the [release script](../../deploy/release.sh).
- Assumption | Production deployment stays manual through the GitHub Actions UI. The selected workflow run targets its current `main` commit, so a failed newer release cannot silently deploy an older one.

## Specification approval

- Status | Approved by the requester on 2026-12-11
- Version | 1
- Evidence | "i approve"
