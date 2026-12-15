# Monitoring Mia Kalender

Grafana Cloud Free runs public HTTPS checks independently of Hetzner. On Hetzner, Caddy and the OpenTelemetry Java agent send operational data through Alloy to Grafana. Alloy has no published ports. The calendar can work while the collector or Grafana is unavailable.

The three checks cover the `www` homepage and `/actuator/health` on both hostnames. The bare-host check measures that hostname’s certificate directly and accepts a redirect to the canonical health URL. Two European probes run each check every five minutes, preferring IPv6 where available. That is up to 53,568 API executions in a 31-day month, within the Free allowance of 100,000. Cloud telemetry retention is 14 days. Keep the stack on Free and review usage in the Grafana Cloud portal. [Grafana Cloud Free](https://grafana.com/products/cloud/free-tier/) · [Synthetic Monitoring limits](https://grafana.com/products/cloud/synthetic-monitoring/)

## One-time production setup

1. **Create a Grafana Cloud Free stack.** Choose a European region and open the Grafana stack. In **Administration → Users and access → Service accounts**, create a dedicated account with the **Admin** role and generate a token for GitHub provisioning.
2. **Enable Synthetic Monitoring.** Open **Testing & synthetics → Synthetics → Configuration → General**. Use the REST backend listed under **Your backend address is** for `synthetic_url`. It starts with `synthetic-monitoring-api`. Prefix it with `https://` and omit the port and path. The address beginning with `synthetic-monitoring-grpc` is for private probes. In **Access tokens**, generate a Synthetic Monitoring token. [Synthetic Monitoring API setup](https://grafana.com/docs/grafana-cloud/observe-and-act/testing/synthetic-monitoring/api-reference/)
3. **Get the OTLP ingest values.** In the Cloud portal, open your stack’s **OpenTelemetry → Configure** page. Copy the endpoint (ending in `/otlp`), instance ID, and an ingest-only Grafana Cloud access-policy token scoped to that stack with `metrics:write`, `logs:write`, and `traces:write`. [Grafana Cloud OTLP setup](https://grafana.com/docs/grafana-cloud/send-data/otlp/send-data-otlp/)

   Enter the raw access-policy token as `otlp_token`. Alloy builds the Basic authentication header from `otlp_user` and `otlp_token`. The deployment configures the Java agent and Alloy, so skip the generated shell command. Use the `mia-kalender` service in Grafana.
4. **Add one GitHub secret.** Under **Settings → Environments → production → Environment secrets**, create `MONITORING_SETUP`. If deployment uses repository-level secrets, use **Settings → Secrets and variables → Actions** instead. Paste the JSON below with your values. GitHub sends only the OTLP ingest values to Hetzner.

   ```json
   {
     "grafana_url": "https://YOUR-STACK.grafana.net",
     "grafana_token": "GRAFANA_SERVICE_ACCOUNT_TOKEN",
     "synthetic_url": "https://synthetic-monitoring-api-eu-central-0.grafana.net",
     "synthetic_token": "SYNTHETIC_MONITORING_TOKEN",
     "otlp_url": "https://YOUR-OTLP-GATEWAY.grafana.net/otlp",
     "otlp_user": "YOUR_INSTANCE_ID",
     "otlp_token": "OTLP_INGEST_TOKEN",
     "alert_email": "you@example.com"
   }
   ```

   The example uses the Swiss Synthetic Monitoring region. Use the REST backend shown for your stack. [Grafana endpoint list by region](https://grafana.com/docs/grafana-cloud/observe-and-act/testing/synthetic-monitoring/set-up/set-up-private-probes/set-up/#probe-api-server-urls)

5. **Run the existing GitHub deployment flow.** On `main`, run **Set up monitoring** once and wait for it to succeed. After CI publishes the image, run **Deploy to family server** as usual. Repeat **Set up monitoring** when rotating credentials or changing the alert email. Deploy again to load updated ingest credentials into Alloy. The app’s `.env` requires no edits.
6. **Enable filtered Caddy logging once.** In a privileged Hetzner shell after the deploy, run:

   ```sh
   sudo bash /opt/mia-kalender/deploy/monitoring/install-caddy.sh
   ```

   The helper supports the documented systemd Caddy setup with both family hostnames in the main Caddyfile, either combined or in separate blocks. It requires Python 3.9+ and a Caddy build with `log_append`. It backs up the Caddyfile, validates the candidate, and restores the backup if reload fails. If it reports a custom layout or an existing access logger, have the server administrator incorporate [the snippet](deploy/monitoring/caddy-monitoring.caddy) into the relevant site blocks and validate before reloading. Keep the bare-domain redirect in place if present.

## Check that it works

1. Open **Dashboards → Mia Kalender monitoring → Mia Kalender health**. Allow up to ten minutes for probe results. Each of the three checks should have two healthy probe lines, and the dashboard should show app HTTP and JVM metrics.
2. Open the family homepage and refresh **Incoming HTTP requests**. In **Explore → Loki**, `{service_name="mia-caddy"} | logfmt` shows the method, route group, response status, duration in seconds, and generated request ID. To match a proxied request in **Explore → Tempo**, use `{ span.mia.request.id = "REQUEST_ID" }`. The access log covers requests handled by the configured family site blocks, including their explicit redirects.
3. Send a **Testbenachrichtigung** from an enrolled device. In **Explore → Tempo**, `{ resource.service.name = "mia-kalender" && span.mia.push.provider != nil }` shows Web Push spans. Inspect the provider, response status and duration. A provider response confirms acceptance, while the device confirms delivery. Scheduled sends may have no matching incoming request.
4. In **Alerting → Contact points**, test **Mia Kalender monitoring** and confirm you receive the email. Under **Alert rules**, verify three availability rules and the certificate expiry rule. Availability alerts when a check has no successful sample in the last ten minutes or probe data disappears. The certificate rule warns at seven days. Wait for two probe rounds before investigating initial missing-data alerts.
5. For a delivery drill without interrupting the calendar, temporarily change the body matcher of **mia-www-home** in **Synthetics** to a unique nonexistent string. Wait for the alert, rerun **Set up monitoring** to restore the matcher, then check that the alert resolves. This intentionally raises a monitoring alert while the live site remains available.

## Local lab

From the repository root, start an isolated stack with a disposable password and fresh database. The lab sends telemetry to the local Grafana container.

```sh
DB_PASSWORD=disposable-monitoring-lab docker compose -p mia-monitoring-lab \
  -f compose.yaml -f compose.monitoring.yaml up --build --wait
```

Open [the local calendar](http://localhost:8180) and [local Grafana](http://localhost:3000) using `admin` / `admin`. Generate requests in the calendar, then use **Explore** with the same Loki and Tempo queries. In **Prometheus**, try `jvm_memory_used_bytes` or `http_server_request_duration_seconds_count`. The Cloud workflow provisions public probes and alerts separately.

Use the same Compose prefix with `stop app` to simulate an upstream outage at Caddy, `up -d app` to recover, or `down` to stop the lab and retain its volumes.

## Investigate an alert

| Symptom | Where to look |
| --- | --- |
| Only one hostname fails, or a phone reports a certificate mismatch | Inspect that check’s DNS and TLS details in **Synthetics**. Compare its A and AAAA records with current Hetzner addresses. Verify the exact hostname and certificate over each published IP family. |
| Homepage and health both fail | Check Caddy and the deployment job first. A public 502 usually means the upstream app is unavailable. On Hetzner, check `curl -fsS http://127.0.0.1:8080/actuator/health` using the configured app port. |
| Public probes are green but app telemetry is missing | In GitHub Actions, confirm **Store the ingest credential on the server** succeeded, then confirm **Deploy to family server** ran afterward. Open the calendar, wait two minutes, and look for `jvm_memory_used_bytes` in Explore with the stack’s Prometheus data source. |
| Alloy reports HTTP 401 or 403 | Check that the instance ID and raw ingest token come from the same Grafana Cloud stack. Check the token’s expiration and write scopes for metrics, logs, and traces. After correcting the secret, rerun setup and deployment in that order. |
| App metrics arrive but incoming request logs are missing | Confirm the one-time Caddy setup succeeded and Caddy is writing its dedicated access log. Query `{service_name="mia-caddy"}` in Explore with the stack’s Loki data source. |
| Reminder delivery fails | Look up the Web Push span in Tempo. Check the provider status and timing, then verify device permission and subscription in the calendar. |

Caddy access logging excludes raw request and response headers, URLs, IPs and bodies. Alloy reconstructs the exported access records from safe fields, strips SQL spans, and exports only supported app metrics and HTTP spans. App console logs, invite codes, cookies, push endpoint paths, and calendar records stay outside the telemetry pipeline. Public probes observe DNS and TLS failures before requests reach the site.

If app telemetry is still missing after both workflows succeed, read the collector’s recent errors on Hetzner. Share only the error line, with any credentials removed.

```sh
cd /opt/mia-kalender/deploy
docker compose -p mia-monitoring --env-file monitoring/.ingest.env \
  -f monitoring/compose.yaml logs --tail=60 mia-alloy
```

## Database backups

The **Backup and weekly email job history** panel shows start, archive creation, cleanup, mail acceptance, and completion events. Each entry records the Swiss schedule date, status, elapsed time on completion, and the number of affected files where applicable. For a closer look, use `{service_name="mia-backups"} | logfmt` in Loki. A mail acceptance event means the provider accepted the message. Check your inbox to confirm receipt.

Backup and weekly email alerts use the existing Grafana email contact. Open the relevant job events to identify the failed action. After a failed backup, verify that the last good archive remains downloadable. If a weekly email reports `attachment_too_large`, download the archive from the admin console and keep it separately from the server. [Backup setup and recovery](deploy/README.md#daily-backups-and-weekly-email)
