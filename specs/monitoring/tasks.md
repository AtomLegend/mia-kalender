# Monitoring Tasks

- [x] Package the Java agent and filter exported telemetry through Alloy.
- [x] Add validated Caddy access logging and integrate Alloy into normal releases.
- [x] Add repeatable Grafana Cloud provisioning and an isolated Docker lab.
- [x] Document setup, request inspection, troubleshooting, and the alert drill in [Monitoring.md](../../Monitoring.md).
- [x] Run provisioning tests, verify request correlation and privacy in local Grafana, and simulate a local upstream outage and recovery.
- [x] Obtain independent verification. The reviewer confirmed the Synthetic API routes, initial-host TLS checking, and compatibility when rolling back to images without the agent.
- [ ] Verify live Cloud provisioning, Hetzner log ingestion, and alert email delivery after the owner configures the stack.
