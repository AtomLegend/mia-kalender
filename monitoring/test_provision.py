import json
import tempfile
import unittest
from pathlib import Path

import provision


class ProvisionTests(unittest.TestCase):
    def test_check_provisioning_is_repeatable(self):
        checks = {}
        probes = [
            {"name": "Frankfurt disabled", "public": True, "online": True, "disabled": True, "id": 5},
            {"name": "Frankfurt", "public": True, "online": True, "id": 1},
            {"name": "Amsterdam", "public": True, "online": True, "id": 2},
        ]

        def api(method, path, data=None):
            if method == "GET":
                return probes if path == "/api/v1/probe/list" else list(checks.values())
            self.assertEqual(data["probes"], [1, 2])
            self.assertEqual(data["frequency"], 300000)
            self.assertEqual(data["settings"]["http"]["ipVersion"], "Any")
            self.assertFalse(data["settings"]["http"]["tlsConfig"]["insecureSkipVerify"])
            if path == "/api/v1/check/add":
                self.assertNotIn(data["job"], checks)
                data.update(id=len(checks) + 1, tenantId=42)
            else:
                self.assertEqual(path, "/api/v1/check/update")
                self.assertEqual(data["id"], checks[data["job"]]["id"])
                self.assertEqual(data["tenantId"], 42)
            checks[data["job"]] = data

        provision.upsert_checks(api)
        original = dict(checks)
        provision.upsert_checks(api)
        self.assertEqual(checks, original)
        self.assertEqual(len(checks), 3)

    def test_grafana_resources_are_updated_in_place(self):
        resources = {}
        mutations = []

        def api(method, path, data=None, missing_ok=False):
            if method == "GET":
                if path == "/api/datasources":
                    return [{"type": kind, "uid": kind, "name": "grafanacloud-" + kind}
                            for kind in ("loki", "prometheus")]
                if path.endswith("contact-points"):
                    return [resources[path + "/" + provision.CONTACT]] if path + "/" + provision.CONTACT in resources else []
                return resources.get(path)
            mutations.append((method, path))
            key = path
            if path == "/api/folders" or path.endswith(("contact-points", "alert-rules")):
                key += "/" + data["uid"]
            resources[key] = data

        provision.provision_grafana(api, "one@example.test")
        mutations.clear()
        provision.provision_grafana(api, "two@example.test")
        self.assertEqual(len(mutations), 8)
        self.assertEqual([method for method, _ in mutations].count("PUT"), 7)
        self.assertEqual(resources["/api/v1/provisioning/contact-points/mia-monitor-email"]["settings"],
                         {"addresses": "two@example.test"})

    def test_only_validated_ingest_values_are_written(self):
        settings = {
            "grafana_url": "https://family.grafana.net",
            "grafana_token": "grafana-admin-token",
            "synthetic_url": "https://synthetic-monitoring-api-eu-west-2.grafana.net",
            "synthetic_token": "synthetic-admin-token",
            "otlp_url": "https://otlp-gateway-prod-eu-west-2.grafana.net/otlp/",
            "otlp_user": "10001",
            "otlp_token": "grafana-ingest-token",
            "alert_email": "family@example.test",
        }
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "ingest.env"
            provision.write_ingest_file(path, provision.read_settings(json.dumps(settings)))
            self.assertEqual(path.read_text().splitlines(), [
                "MIA_OTLP_ENDPOINT=https://otlp-gateway-prod-eu-west-2.grafana.net/otlp",
                "MIA_OTLP_USER=10001", "MIA_OTLP_TOKEN=grafana-ingest-token",
            ])
        for url in ("http://family.grafana.net", "https://family.grafana.net@malicious.test"):
            with self.subTest(url=url), self.assertRaises(provision.SetupError):
                provision.read_settings(json.dumps(dict(settings, grafana_url=url)))


if __name__ == "__main__":
    unittest.main()
