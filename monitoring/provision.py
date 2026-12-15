"""Provision just the Mia Kalender resources in a Grafana Cloud stack."""
import argparse
import json
import os
import re
import sys
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, Request, build_opener

FOLDER = "mia-monitoring"
CONTACT = "mia-monitor-email"
RECEIVER = "Mia Kalender monitoring"
HOST = "werhuetetmia.ch"
HEALTH = "/actuator/health"
CHECKS = {
    "mia-www-home": (f"https://www.{HOST}/", "Mia Kalender"),
    "mia-www-health": (f"https://www.{HOST}{HEALTH}", r'"status"\s*:\s*"UP"'),
    "mia-bare-health": (f"https://{HOST}{HEALTH}", None),
}


class SetupError(Exception):
    pass


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def read_settings(raw):
    patterns = {
        "grafana_url": r"https://[a-z0-9-]+\.grafana\.net/?",
        "synthetic_url": r"https://synthetic-monitoring-api[a-z0-9.-]*\.grafana\.net/?",
        "otlp_url": r"https://otlp-gateway[a-z0-9.-]*\.grafana\.net/otlp/?",
        "otlp_user": r"[0-9]+",
        "otlp_token": r"[a-zA-Z0-9_.+=/-]{16,4096}",
        "grafana_token": r"[a-zA-Z0-9_.+=/-]{16,4096}",
        "synthetic_token": r"[a-zA-Z0-9_.+=/-]{16,4096}",
        "alert_email": r"[A-Za-z0-9_.+%-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}",
    }
    try:
        settings = json.loads(raw)
    except json.JSONDecodeError:
        raise SetupError("MONITORING_SETUP must be a valid JSON object.") from None
    if not isinstance(settings, dict):
        raise SetupError("MONITORING_SETUP must be a JSON object.")
    for key, pattern in patterns.items():
        value = settings.get(key)
        if not isinstance(value, str) or not re.fullmatch(pattern, value):
            raise SetupError(f"Check the {key} value in MONITORING_SETUP.")
        if key.endswith("_url"):
            settings[key] = value.rstrip("/")
    return settings


def client(base, token):
    opener = build_opener(NoRedirect())

    def request(method, path, data=None, missing_ok=False):
        body = None if data is None else json.dumps(data).encode()
        msg = Request(base + path, data=body, method=method, headers={
            "Authorization": "Bearer " + token,
            "Content-Type": "application/json",
            "X-Disable-Provenance": "true",
        })
        try:
            with opener.open(msg, timeout=20) as response:
                raw = response.read()
                return json.loads(raw) if raw else None
        except HTTPError as error:
            if error.code == 404 and missing_ok:
                return None
            raise SetupError(f"{method} {path} returned HTTP {error.code}. Check the token and stack configuration.") from None
        except (URLError, TimeoutError, ValueError):
            raise SetupError(f"{method} {path} could not complete.") from None

    return request


def upsert_checks(api):
    # Pick two nearby probes in separate cities so the same check exercises two networks.
    probes = api("GET", "/api/v1/probe/list")
    selected = []
    for city in ("Frankfurt", "Amsterdam", "London", "Paris", "Zurich", "Stockholm", "Warsaw"):
        match = next((p for p in probes if p["public"] and p["online"] and not p.get("disabled")
                      and not p.get("deprecated") and p["name"].startswith(city)), None)
        if match:
            selected.append(match["id"])
        if len(selected) == 2:
            break
    if len(selected) != 2:
        raise SetupError("Two supported European public probes must be online.")
    existing = api("GET", "/api/v1/check/list")
    for job, (target, body) in CHECKS.items():
        check = {
            "job": job, "target": target, "frequency": 300000, "timeout": 10000,
            "enabled": True, "probes": selected, "labels": [], "alertSensitivity": "none",
            "settings": {"http": {
                "method": "GET", "ipVersion": "Any", "validStatusCodes": [200],
                "failIfNotSSL": True, "noFollowRedirects": True,
                "tlsConfig": {"insecureSkipVerify": False},
            }},
        }
        http = check["settings"]["http"]
        if body:
            http["failIfBodyNotMatchesRegexp"] = [body]
        else:
            http["validStatusCodes"] = [200, 301, 302, 307, 308]
            http["failIfHeaderNotMatchesRegexp"] = [{
                "header": "Location", "regexp": rf"^https://www\.{re.escape(HOST)}{HEALTH}$",
                "allowMissing": True,
            }]
        matches = [item for item in existing if item["job"] == job]
        if len(matches) > 1:
            raise SetupError(f"More than one Synthetic Monitoring check uses {job}.")
        if matches:
            previous = matches[0]
            check.update(id=previous["id"], tenantId=previous["tenantId"])
            api("POST", "/api/v1/check/update", check)
        else:
            api("POST", "/api/v1/check/add", check)


def alert_rule(uid, title, query, less_than, prometheus, no_data, pending, summary):
    return {
        "uid": uid, "title": title, "folderUID": FOLDER, "ruleGroup": "Mia Kalender",
        "condition": "B", "for": pending, "noDataState": no_data, "execErrState": "Error",
        "annotations": {"summary": summary}, "labels": {"service": "mia-kalender"},
        "notificationSettings": {"receiver": RECEIVER},
        "data": [
            {
                "refId": "A", "relativeTimeRange": {"from": 900, "to": 0},
                "datasourceUid": prometheus["uid"],
                "model": {"refId": "A", "instant": True, "range": False, "expr": query,
                          "datasource": prometheus},
            },
            {
                "refId": "B", "relativeTimeRange": {"from": 0, "to": 0},
                "datasourceUid": "__expr__",
                "model": {
                    "refId": "B", "type": "threshold", "expression": "A",
                    "datasource": {"uid": "__expr__", "type": "__expr__"},
                    "conditions": [{"type": "query", "evaluator": {"type": "lt", "params": [less_than]}}],
                },
            },
        ],
    }


def provision_grafana(api, email):
    if api("GET", f"/api/folders/{FOLDER}", missing_ok=True) is None:
        api("POST", "/api/folders", {"uid": FOLDER, "title": "Mia Kalender monitoring"})

    sources = api("GET", "/api/datasources")

    def source(kind, preferred):
        matches = [item for item in sources if item["type"] == kind]
        chosen = next((item for item in matches if item["name"].startswith(preferred)), None)
        chosen = chosen or next((item for item in matches if item.get("isDefault")), None)
        if not chosen and len(matches) == 1:
            chosen = matches[0]
        if not chosen:
            raise SetupError(f"Could not identify the Grafana Cloud {kind} data source.")
        return {"type": kind, "uid": chosen["uid"]}

    prometheus = source("prometheus", "grafanacloud-")
    loki = source("loki", "grafanacloud-")
    draw_dashboard(api, prometheus, loki)

    contact = {"uid": CONTACT, "name": RECEIVER, "type": "email", "settings": {"addresses": email}}
    contact_path = "/api/v1/provisioning/contact-points"
    if any(point["uid"] == CONTACT for point in api("GET", contact_path)):
        api("PUT", f"{contact_path}/{CONTACT}", contact)
    else:
        api("POST", contact_path, contact)

    rule_path = "/api/v1/provisioning/alert-rules"
    rules = []
    for job, (target, _) in CHECKS.items():
        rules.append(alert_rule(
            job, "Public HTTPS unavailable: " + job.removeprefix("mia-"),
            f'max(max_over_time(probe_success{{job="{job}"}}[10m]))',
            1, prometheus, "Alerting", "1m", f"Both probes are failing or probe data is missing for {target}.",
        ))
    rules.append(alert_rule(
        "mia-cert-expiry", "Mia Kalender TLS certificate expires within 7 days",
        'min by (job) (probe_ssl_earliest_cert_expiry{job=~"mia-(www-home|www-health|bare-health)"}) - time()',
        7 * 86400, prometheus, "OK", "5m", "Check public TLS certificate renewal for {{ $labels.job }}.",
    ))
    for suffix, title, metric, grace in [
        ("daily", "Daily database backup needs attention", "mia_backup", 3600),
        ("mail", "Weekly database backup email needs attention", "mia_backup_mail", 4 * 3600),
    ]:
        enabled = "(max(mia_backup_enabled) == 1)"
        failed = f"(max({metric}_failed) > bool 0)"
        due = f"(time() - max({metric}_expected_epoch) > bool {grace})"
        missing = f"(max({metric}_expected_epoch) - max({metric}_last_success_epoch) > bool 0)"
        query = (
            f"((1 - clamp_max({failed} + {due} * {missing}, 1)) and on() {enabled})"
            f" or (vector(0) and on() {enabled})"
            " or ((vector(0) and on() (max(max_over_time(mia_backup_enabled[48h])) == 1))"
            " unless on() max(mia_backup_enabled)) or vector(1)"
        )
        rules.append(alert_rule(
            f"mia-backup-{suffix}", title, query, 1, prometheus, "OK", "2m", title,
        ))
    for rule in rules:
        path = f"{rule_path}/{rule['uid']}"
        if api("GET", path, missing_ok=True) is not None:
            api("PUT", path, rule)
        else:
            api("POST", rule_path, rule)


def draw_dashboard(api, prometheus, loki):
    panels = [
        ("Public HTTPS by probe (1 = up)", 'probe_success{job=~"mia-(www-home|www-health|bare-health)"}', "short"),
        ("Minimum TLS certificate lifetime", 'min by(job)(probe_ssl_earliest_cert_expiry{job=~"mia-(www-home|www-health|bare-health)"}) - time()', "s"),
        ("App HTTP requests per second", 'sum(rate(http_server_request_duration_seconds_count[5m]))', "reqps"),
        ("App HTTP 5xx per second", 'sum(rate(http_server_request_duration_seconds_count{http_response_status_code=~"5.."}[5m]))', "reqps"),
        ("App HTTP p95 latency", 'histogram_quantile(0.95,sum by(le)(rate(http_server_request_duration_seconds_bucket[5m])))', "s"),
        ("JVM memory", 'sum by(jvm_memory_type)(jvm_memory_used_bytes)', "bytes"),
        ("Database pool connections", 'hikaricp_connections_active or hikaricp_connections_idle', "short"),
        ("JVM thread count", 'sum(jvm_thread_count)', "short"),
        ("Incoming HTTP requests", '{service_name="mia-caddy"}', ""),
        ("Backup and weekly email job history", '{service_name="mia-backups"} | logfmt', ""),
    ]
    dashboard = []
    for index, (title, expr, unit) in enumerate(panels):
        logs = not unit
        datasource = loki if logs else prometheus
        dashboard.append({
            "id": index + 1, "title": title, "type": "logs" if logs else "timeseries",
            "datasource": datasource,
            "targets": [{"refId": "A", "expr": expr, "datasource": datasource}],
            "fieldConfig": {"defaults": {"unit": unit}, "overrides": []},
            "gridPos": {"x": 0 if logs else 12 * (index % 2),
                        "y": 32 + 8 * (index - 8) if logs else 8 * (index // 2),
                        "w": 24 if logs else 12, "h": 8},
        })
    api("POST", "/api/dashboards/db", {
        "folderUid": FOLDER, "overwrite": True,
        "dashboard": {"uid": FOLDER, "title": "Mia Kalender health", "schemaVersion": 39,
                      "tags": ["mia-kalender"], "refresh": "1m", "time": {"from": "now-1h", "to": "now"},
                      "panels": dashboard},
    })


def write_ingest_file(path, settings):
    # Only the data-plane token belongs on the server; Grafana and Synthetic admin tokens stay in GitHub.
    with Path(path).open("x") as output:
        for suffix in ("url", "user", "token"):
            key = "ENDPOINT" if suffix == "url" else suffix.upper()
            output.write(f"MIA_OTLP_{key}={settings['otlp_' + suffix]}\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ingest-file", required=True)
    args = parser.parse_args()
    try:
        settings = read_settings(os.environ.get("MONITORING_SETUP", ""))
        upsert_checks(client(settings["synthetic_url"], settings["synthetic_token"]))
        provision_grafana(client(settings["grafana_url"], settings["grafana_token"]), settings["alert_email"])
        os.umask(0o077)
        write_ingest_file(args.ingest_file, settings)
    except SetupError as error:
        sys.exit(str(error))
    except (KeyError, ValueError, TypeError, OSError):
        sys.exit("Monitoring setup received an unexpected response or could not write its ingest configuration.")
    print("Grafana dashboard, uptime checks, and email rules are configured.")


if __name__ == "__main__":
    main()
