# Daily Database Backup and Restore Specification

Draft v2

## Purpose and scope

Recover Mia Kalender after data loss or a server rebuild. Create one daily PostgreSQL backup, retain a rolling week of daily backups, and make the job visible in Grafana. Email one encrypted backup each week and provide a restore flow in the administrator console.

## Acceptance criteria

- **AC-1 Daily backup.** The backend attempts a backup each day at 03:00 Europe/Zurich by default. A completed backup contains a consistent PostgreSQL custom-format dump that can be restored with `pg_restore`. Store it in a private persistent location that survives application deployments. Use the schedule date to prevent duplicate daily backups after a restart or concurrent attempt. Attempt a missed backup on startup if today's scheduled time has passed.
- **AC-2 Retention.** After a successful backup, delete daily archives outside the seven-date retention window. Keep existing recovery files if the new backup fails. Expire only files owned by the daily job. Report retention errors and preserve the newly completed backup when cleanup fails.
- **AC-3 Grafana.** Show each job's start time, result, elapsed time, and actions such as creating a backup, pruning expired backups, or reporting an error. Export operational metadata only. Keep database contents, credentials, and local file paths out of telemetry.
- **AC-4 Email.** Use the existing Grafana email contact to notify the owner of backup or retention failure and warn when an expected backup has gone missing. Verify email routing with a controlled test.
- **AC-5 Admin recovery.** A signed-in administrator can download a daily backup for safekeeping. From a freshly initialized installation with an administrator account, use **Import backup** to upload an archive created by this installation or its predecessor. Require password re-entry and explicit confirmation of the recovery operation. Preserve the destination administrator's access and require fresh family sign-ins. Importing a backup into an installation with existing family data is outside the proposed browser flow.
- **AC-6 Restore protection.** Verify the authenticity of the uploaded archive before processing its PostgreSQL dump. Reject modified, unsigned, invalid, or incompatible archives. Keep the destination usable if validation or restoration fails. Prove recovery by importing into a fresh installation and checking the restored schedule and family records. Document how to recover an exported file and establish archive trust on a replacement server.
- **AC-7 Weekly email.** Send the owner's configured address an encrypted backup attachment after the successful Sunday backup, in Europe/Zurich time. Record delivery attempts in Grafana and retry temporary mail failures without routinely sending duplicates. Alert the owner if the attachment exceeds the configured mail size limit or delivery fails after retries. Keep the recovery key separate from the email. Verify that the emailed file and separately held recovery material suffice to restore on a replacement installation.

## Evidence and assumptions

- The deployment already takes a PostgreSQL custom-format dump before updating an existing release. Deployment snapshots have their own recovery procedure. [Deployment runbook](../../deploy/README.md)
- The application already has a password-protected admin console and a Grafana Cloud provisioning workflow with an email contact. Live Grafana delivery depends on production telemetry working. [Monitoring guide](../../Monitoring.md)
- Daily archives stay on Hetzner. For now the weekly email provides a copy outside the server, and the administrator can download newer backups. A separate offsite backup service is deferred. Recovery after disk loss depends on a retained copy and the separately stored recovery material.
- Grafana's email contact is used for failure alerts. Sending backup attachments requires a separate mail sender. No outbound mail credentials are configured in the repository. [Grafana email contact configuration](https://grafana.com/docs/grafana/latest/alerting/configure-notifications/manage-contact-points/integrations/configure-email/)
- The authenticated archive wraps a standard PostgreSQL dump. A database dump can contain executable database commands, so archive authenticity is required for browser-based recovery. [PostgreSQL restore documentation](https://www.postgresql.org/docs/17/app-pgrestore.html)

## Specification approval

- Status | Approved
- Approver, date, version, and evidence | Requester, 2026-12-15, draft v2, “lets go” in response to the request to approve draft v2
