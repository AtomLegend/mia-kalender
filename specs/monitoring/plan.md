# Mia Kalender Monitoring Implementation Plan

The requester approved the specification and technical plan on 2026-12-14 in the conversation. See [specification](spec.md).

1. Package a pinned OpenTelemetry Java agent and ship an opt-in Alloy configuration through the existing release workflow. Export only safe span and metric fields. Publish no collector ports.
2. Install filtered request logging in the existing Caddy sites with a one-time, validated, reversible operation. Collect only the dedicated log.
3. Provision Grafana Cloud checks, a dashboard, an email contact point, and alert rules through a rerunnable GitHub workflow. Add a local Docker lab.
4. Add Monitoring.md. Validate config, simulate phone and app outages, and inspect test telemetry for secrets. Keep checks requiring the owner's Grafana Cloud account pending until that account is configured.
