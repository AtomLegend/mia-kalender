# Daily Database Backup and Restore Tasks

## Implementation

- [x] T-1 | Daily scheduler, run ledger, encrypted and signed archive, persistent storage, and seven-day pruning | AC-1, AC-2.
- [x] T-2 | Protected deployment settings and weekly Resend delivery | AC-7.
- [x] T-3 | Allowlisted Alloy events, Grafana metrics, job history, and email rules | AC-3, AC-4.
- [x] T-4 | Admin download and fresh-install import with isolated staging | AC-5, AC-6.
- [x] T-5 | Setup, key storage, monitoring, and recovery documentation | AC-1 through AC-7.

## Testing

- [x] AC-1 and AC-2 | The Java 21 Gradle and PostgreSQL suite passed. Tests cover archive tampering, wrong keys, incompatible schema versions, and seven-date retention. The Docker drill generated a daily dump from a populated database.
- [x] AC-3 and AC-4 | Three provisioning tests passed. Local Grafana received job events and metrics. Both backup alert expressions evaluated healthy with valid samples, and the daily rule reported failure after changing the disposable job state.
- [x] AC-5 and AC-6 | The two-database Docker drill passed. It verified an unauthenticated download rejection, CSRF enforcement, rejection of a modified archive, safe import into an empty database, refusal to import again into that database, and preserved destination admin access. A phone-sized Playwright browser completed the valid import.
- [x] AC-7 | Mock mail responses verified provider idempotency keys, retriable and terminal statuses, and rejection of oversized attachments before contacting the provider. The recovery drill used the same encrypted file format as the weekly attachment.
- [ ] Live weekly attachment inbox delivery and Grafana Cloud alert email require a verified Resend sender, deployed GitHub settings, and a connected Grafana Cloud stack.

## Independent verification

- The separate native Codex reviewer examined the 2026-12-15 implementation diff against spec v2 and plan v1. The reviewer confirmed isolation of restore process credentials, scratch-table cleanup, restore lock ordering, DST scheduling, archive validation before reconciliation or mailing, and release rollback behavior after corrections. The reviewer independently passed workflow lint, shell syntax, and provisioning checks. Live mail verification remains pending.
