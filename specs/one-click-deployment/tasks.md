# One-Click Deployment Tasks

## Implementation

- [x] T-1 | Resolve the published image from the workflow run SHA | AC-1, AC-2
- [x] T-2 | Remove the admin enable setting from the app and Compose | AC-3
- [x] T-3 | Require admin probes on release and update the runbook | AC-4, AC-5

## Testing

- [x] AC-1, AC-2 | Actionlint passed. Simulated successful, missing, and invalid manifests verified commit selection, digest-only delivery, and no SSH on lookup failures.
- [x] AC-3 | Gradle `check` passed against disposable PostgreSQL with the retired property set to false in the integration tests. The release's two curl probes returned HTTP 200, and all five Playwright tests passed against the Docker build, including admin sign-in and account operations.
- [x] AC-4, AC-5 | Bash syntax and both Compose configurations passed. A simulated legacy installation kept its `.env`, saved a backup, and deployed successfully. Admin probe responses of 307 or 404 triggered rollback with the original image and Compose configuration, including its legacy admin setting.

## Independent verification

- [x] An independent Codex reviewer checked the final working tree against AC-1 through AC-5. The reviewer identified the legacy rollback issue, then verified the recovery changes and reran static checks.
- [ ] Live GitHub Actions and Hetzner verification pending an authorized push and deployment.
