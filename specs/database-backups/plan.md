# Daily Database Backup and Restore Implementation Plan

Draft v1

## Approved specification

[Specification draft v2](spec.md), approved by the requester on 2026-12-15.

## Technical approach

- **Daily job.** Use Spring scheduling with an injected clock and a durable run ledger in a Flyway migration. Check for work at startup and periodically. Claim each Swiss calendar date with a database lock to coordinate with restarts and overlapping instances. Use PostgreSQL 17 client tools in the backend image and a private Compose volume. Run `pg_dump --format=custom` with fixed process arguments, a runtime credential, and a timeout. Publish the archive by atomic rename and reconcile an already published file after a restart. Prune only recognized daily files dated before today minus six days after the archive is published. Keep the existing deploy-time snapshot path separate.
- **Backup file.** Wrap the native dump and a versioned manifest in an encrypted, signed archive. Use AES-GCM for encryption and Ed25519 to sign the encrypted envelope. Include the format and schema version and use a fresh nonce for each archive. Keep the recovery key and signing material in a protected versioned bundle stored separately from the mailbox and server. Write temporary plaintext only to private bounded staging storage and remove it on success and failure. Document how to extract a native dump for command-line recovery.
- **Weekly email.** Use the Resend HTTPS API on its Free plan with one verified sender and one configured recipient. Use the Sunday archive, a persisted provider idempotency key, and a bounded retry window shorter than the provider's 24-hour idempotency window. Retry temporary errors and record terminal failures and oversized mail for Grafana. Cap attachments below both provider and recipient limits, with a conservative configurable default of 15 MiB before mail encoding. Treat provider acceptance and receipt in the owner's inbox as separate checks. Use the existing production GitHub deployment to install the sender credential and backup key bundle from a protected GitHub secret. The one-time setup is sender verification and saving the recovery bundle separately. [Resend pricing](https://resend.com/pricing) · [Resend idempotency](https://resend.com/features/email-api)
- **Grafana.** Send a bounded job event for start, archive creation, pruning, mail attempt, and completion through a dedicated allowlisted Alloy path. Include the event time, job kind, result, elapsed time, counts, and a fixed error code. Use a schedule date to associate events without turning it into a metric label. Export gauges for latest backup success, unresolved job failure, and weekly mail status so an app restart preserves alert state. Add a job history panel and rules for backup, cleanup, or mail failure and missing backups to the existing provisioning script and email contact.
- **Restore.** Add an administrator-only download and import flow in the existing web security chain and React admin console. Use an explicit restore mode during a rebuild. Require CSRF protection, rate-limited re-authentication with the current admin password, explicit confirmation, and strict upload bounds. Verify the configured trusted signature before decrypting or sending the dump to PostgreSQL tools. Restore allowlisted table data into an isolated scratch PostgreSQL instance using a role without superuser permissions and a schema built from the app's migrations. Require a compatible schema version. Validate the staged household records and apply them to the fresh application database in a single transaction. Lock the affected tables and recheck that the destination is empty immediately before import. Preserve the destination admin and discard old sessions, invites, runtime job state, and device registrations. Keep reminder preferences and require devices to enroll again. Never give the restore process production database credentials.

## Implementation steps

1. Add the volume, archive tooling, recovery key setup, and run ledger in `Dockerfile`, Compose, Flyway migrations, and the Kotlin backend. Demonstrate a restorable archive and safe pruning after a simulated restart. Covers AC-1 and AC-2.
2. Add the Resend client, scheduled Sunday delivery, and protected production secret wiring. Demonstrate a single successful mock delivery after a retry and observable terminal failures. Covers AC-7.
3. Add safe event export, metrics, dashboard panels, and email rules to the backend, Alloy, and Grafana provisioning. Demonstrate the event sequence and force a test failure. Covers AC-3 and AC-4.
4. Add the guarded import and download endpoints and admin controls. Exercise a signed restore on a fresh stack and verify failure leaves the destination unchanged. Covers AC-5 and AC-6.
5. Update deployment and monitoring docs with one-time setup, local checks, recovery key handling, scratch restore mode, and a server rebuild drill. Run tests and obtain independent verification. Covers AC-1 through AC-7.

## Verification

- **AC-1 and AC-2** | Run `./gradlew check` with PostgreSQL Testcontainers. Cover startup catch-up, Swiss DST, concurrent attempts, interruption after file publication, job and cleanup failure, date-window pruning, and a native `pg_restore` drill.
- **AC-3 and AC-4** | Run `python3 -m unittest discover -s monitoring -v` and the Docker monitoring smoke test. Check events and metrics in Grafana, inspect for sensitive fields, and use a controlled failure to check the rule. Verify inbox receipt once production Grafana is configured.
- **AC-5 and AC-6** | Run backend authorization and PostgreSQL recovery tests, `npm --prefix frontend run check`, and Playwright against a fresh Docker stack. Restore shifts, vacations, and reminder settings. Verify existing-data refusal and rejection of an invalid signature, malformed archive, wrong key, unsupported schema, duplicate request, and unauthorized upload. Check the destination admin still works.
- **AC-7** | Use a mock mail API to exercise retries, restarts, duplicate suppression, and size rejection. Restore a mock emailed attachment in the Docker drill. Verify a real delivery after sender setup.

## Risks and recovery

Loss of the recovery key prevents decryption. A protected copy of the key bundle is required for the mailbox copy to be usable after server loss. A weekly attachment can lag behind the latest daily archive by up to a week. Successful application backups continue when mail delivery or Grafana is unavailable. Existing installations with data continue to use the documented maintenance restore procedure.

## Plan approval

- Status | Approved
- Approver, date, version, and evidence | Requester, 2026-12-15, draft v1, “lets goooo :)” in response to the request to approve plan v1
