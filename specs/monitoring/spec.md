# Mia Kalender Monitoring Specification

Use Grafana Cloud Free for external uptime checks and send sanitized operational data through Alloy. Inspect HTTP into Caddy and HTTP out of the app, including Web Push. Never export request bodies, credentials, session or invite tokens, client IP addresses, or family records. Keep the calendar available independently of monitoring.

- AC-1. The owner can see public uptime, certificate health, app health, and HTTP request activity.
- AC-2. The setup has no additional subscription cost and normal deploys require no monitoring commands.
- AC-3. A separate Monitoring.md documents setup, verification, and incident troubleshooting.
- AC-4. Repeat setup safely, redact before export, and verify the alert and request inspection flow.

The requester approved the behavior and setup with “Implement the plan” on 2026-12-14.
