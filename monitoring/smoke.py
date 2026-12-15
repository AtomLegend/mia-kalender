"""Verify telemetry and an upstream outage in the disposable local Compose lab."""
import json
import os
import re
import secrets
import subprocess
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

COMPOSE = ["docker", "compose", "-p", "mia-monitoring-lab",
           "-f", "compose.yaml", "-f", "compose.monitoring.yaml"]
CANARY = "MIA_CANARY_" + secrets.token_hex(8)
SPOOFED_ID = "12345678-1234-1234-1234-123456789abc"
TRACE_ID = secrets.token_hex(16)


def response(port, path, headers=None):
    with urlopen(Request(f"http://127.0.0.1:{port}{path}", headers=headers or {}), timeout=5) as result:
        return result.read()


def grafana(path, **query):
    if query:
        path += "?" + urlencode(query)
    return json.loads(response(3000, path, {"Authorization": "Basic YWRtaW46YWRtaW4="}))


def query(source, path, **params):
    return grafana(f"/api/datasources/proxy/uid/{source}{path}", **params)


def wait_for(check, label):
    until = time.monotonic() + 90
    while time.monotonic() < until:
        try:
            result = check()
            if result:
                return result
        except OSError:
            pass
        time.sleep(2)
    raise AssertionError(f"Timed out waiting for {label}")


def attributes(fields):
    return [{"key": key, "value": {"stringValue": value}} for key, value in fields.items()]


def inject_push_span():
    now = time.time_ns()
    bad_attrs = attributes({"secret": CANARY})
    span = {
        "kind": 3, "traceId": TRACE_ID, "spanId": secrets.token_hex(8), "name": CANARY,
        "traceState": "token=" + CANARY,
        "startTimeUnixNano": str(now - 10000000), "endTimeUnixNano": str(now),
        "status": {"code": 2, "message": CANARY},
        "attributes": attributes({
            "server.address": "fcm.googleapis.com", "http.request.method": "POST",
            "url.full": "https://fcm.googleapis.com/fcm/send/" + CANARY,
            "http.request.header.authorization": CANARY,
        }),
        "events": [{"name": CANARY, "timeUnixNano": str(now), "attributes": bad_attrs}],
    }
    linked = dict(span, spanId=secrets.token_hex(8), links=[{
        "traceId": secrets.token_hex(16), "spanId": secrets.token_hex(8),
        "traceState": "secret=" + CANARY, "attributes": bad_attrs,
    }])
    data = {"resourceSpans": [{
        "resource": {"attributes": bad_attrs},
        "scopeSpans": [{"scope": {"name": CANARY, "version": CANARY, "attributes": bad_attrs},
                        "spans": [span, linked]}],
    }]}
    subprocess.run(COMPOSE + ["exec", "-T", "app", "curl", "--fail", "--silent", "--show-error",
                              "-H", "Content-Type: application/json", "--data-binary", "@-",
                              "http://mia-alloy:4318/v1/traces"], input=json.dumps(data),
                   text=True, check=True, capture_output=True)


def main():
    wait_for(lambda: response(8180, "/actuator/health"), "calendar health")
    start = time.time_ns()
    response(8180, "/actuator/health?invite=" + CANARY, {
        "Authorization": "Bearer " + CANARY, "Cookie": "SESSION=" + CANARY,
        "X-Mia-Request-Id": SPOOFED_ID,
    })
    inject_push_span()

    def access_log():
        result = query("loki", "/loki/api/v1/query_range", start=start,
                       query='{service_name="mia-caddy"} |= "route=/actuator/health"')["data"]["result"]
        return next((line for stream in result for _, line, *_ in stream["values"]), None)

    line = wait_for(access_log, "Caddy access log")
    assert CANARY not in line and SPOOFED_ID not in line and "status=200" in line, line
    request_id = re.search(r"request_id=([a-f0-9-]{36})", line)[1]
    search = '{ span.mia.request.id = "' + request_id + '" }'
    inbound = wait_for(lambda: query("tempo", "/api/search", q=search).get("traces"), "correlated server span")
    for trace_id in (inbound[0]["traceID"], TRACE_ID):
        trace = wait_for(lambda: query("tempo", "/api/traces/" + trace_id), "trace details")
        assert CANARY not in json.dumps(trace) and SPOOFED_ID not in json.dumps(trace), "Sensitive trace field exported"
    assert "Google" in json.dumps(trace), "Push provider missing"
    assert "Web Push" in json.dumps(trace), "Push span missing"
    for metric in ("jvm_memory_used_bytes", "hikaricp_connections_active", "hikaricp_connections_idle"):
        wait_for(lambda: query("prometheus", "/api/v1/query", query=metric)["data"]["result"], metric)

    if os.environ.get("MIA_BACKUP_KEY"):
        def backup_finished():
            results = query("loki", "/loki/api/v1/query_range",
                            query='{service_name="mia-backups"} |= "job=backup" |= "action=finished status=success"')
            return results["data"]["result"]

        wait_for(backup_finished, "completed backup event")
        wait_for(lambda: query("prometheus", "/api/v1/query", query="mia_backup_last_success_epoch > 0")["data"]["result"],
                 "successful backup metric")

    subprocess.run(COMPOSE + ["stop", "app"], check=True)
    try:
        response(8180, "/actuator/health")
        raise AssertionError("Expected the stopped upstream to fail")
    except HTTPError as error:
        assert error.code == 502, error.code
    finally:
        subprocess.run(COMPOSE + ["up", "-d", "app"], check=True)
    wait_for(lambda: response(8180, "/actuator/health"), "recovered calendar")
    print("Correlated HTTP, sanitized Web Push, JVM and pool metrics, and upstream outage/recovery verified.")


if __name__ == "__main__":
    main()
