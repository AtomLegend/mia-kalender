"""Exercise the backup and browser recovery API against two disposable Compose databases."""
import http.cookiejar
import json
import os
import secrets
import subprocess
import tempfile
import time
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener, urlopen


IMAGE = os.environ.get("APP_IMAGE", "mia-kalender:local")
SOURCE = "mia-backup-source"
TARGET = "mia-backup-target"
USER = "backup-operator"
PASSWORD = "test-only-administrator-password"


def compose(project, env, *args, data=None):
    return subprocess.run(["docker", "compose", "-p", project, "--profile", "restore", *args],
                          env=env, input=data, check=True, text=True, stdout=subprocess.PIPE).stdout


def check(operation):
    end = time.monotonic() + 100
    while time.monotonic() < end:
        try:
            value = operation()
            if value:
                return value
        except OSError:
            pass
        time.sleep(2)
    raise AssertionError("Timed out waiting for backup or HTTP health")


def browser(port):
    base = f"http://127.0.0.1:{port}"
    client = build_opener(HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def fetch(path, data=None, kind=None, csrf=False):
        headers = {"Content-Type": kind} if kind else {}
        if csrf:
            token = json.loads(fetch("/api/admin/csrf"))
            headers[token["header"]] = token["token"]
        with client.open(Request(base + path, data, headers), timeout=120) as response:
            return response.read()

    return fetch


def login(fetch):
    fetch("/api/admin/login", json.dumps({"username": USER, "password": PASSWORD}).encode(), "application/json", True)


def restore(fetch, archive, password=PASSWORD, csrf=True):
    boundary = secrets.token_hex(12)
    chunks = []
    for key, value in (("password", password), ("confirmed", "true")):
        chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
    chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="backup.miab"\r\n'
                  'Content-Type: application/octet-stream\r\n\r\n'.encode() + archive + b"\r\n")
    chunks.append(f"--{boundary}--\r\n".encode())
    return fetch("/api/admin/backups/import", b"".join(chunks), "multipart/form-data; boundary=" + boundary, csrf)


def status(expected, operation):
    try:
        operation()
    except HTTPError as error:
        assert error.code in expected, (error.code, error.read())
        return
    raise AssertionError(f"Expected HTTP {expected}")


def provision(project, env):
    command = ["docker", "compose", "-p", project, "run", "--rm", "app", "admin", "set-password", USER]
    subprocess.run(["python3", "frontend/e2e/provision-admin.py", *command], env={
        **env, "MIA_E2E_ADMIN_PASSWORD": PASSWORD,
    }, check=True, stdout=subprocess.DEVNULL)


def sql(project, env, statement):
    return compose(project, env, "exec", "-T", "db", "psql", "-U", "mia", "-d", "mia",
                   "-At", "-v", "ON_ERROR_STOP=1", "-c", statement).strip()


def main():
    base = {**os.environ, "DB_PASSWORD": "disposable-backup-test-db-password", "APP_IMAGE": IMAGE,
            "MIA_BACKUP_TIME": "00:00", "MIA_BACKUP_KEY": "", "MIA_RESTORE_MODE": "false",
            "MIA_BACKUP_MAIL_TOKEN": "", "MIA_BACKUP_MAIL_FROM": "", "MIA_BACKUP_MAIL_TO": "",
            "MIA_RESTORE_PASSWORD": "disposable-scratch-password"}
    source = {**base, "APP_PORT": "18180", "PUBLIC_URL": "http://localhost:18180"}
    target = {**base, "APP_PORT": "18181", "PUBLIC_URL": "http://localhost:18181", "MIA_RESTORE_MODE": "true"}
    key = subprocess.check_output(["docker", "run", "--rm", IMAGE, "backup", "generate-key"], text=True).strip()
    target["MIA_BACKUP_KEY"] = key
    try:
        compose(SOURCE, source, "up", "--no-build", "-d", "--wait", "app")
        provision(SOURCE, source)
        sql(SOURCE, source, """
            INSERT INTO family_member (id, display_name, caregiver) VALUES ('test-caregiver', 'Recovery test', true);
            INSERT INTO caregiver_vacation VALUES ('d9c2d8ae-d914-4afd-bfb5-653e23560fb1', 'test-caregiver',
                'Recovery test vacation', '2030-02-01', '2030-02-02');
            INSERT INTO reminder_preference VALUES ('test-caregiver', true, 1, '18:30');
            INSERT INTO care_shift (id, starts_at, ends_at, caregivers, note, weekly, interval_weeks)
                VALUES ('6c7d00d4-61d4-4b3d-a097-b4c389946cde', '2030-01-01 10:00', '2030-01-01 12:00',
                ARRAY['test-caregiver'], 'Recovery test shift', true, 2);
            INSERT INTO calendar_history VALUES ('afca8f4a-6a47-4c60-a40c-1f5dd3664714', now(),
                'test-caregiver', 'Recovery test', '6c7d00d4-61d4-4b3d-a097-b4c389946cde',
                'shift', 'edited', 'event', '2030-01-01',
                '{"event":{"before":{"note":"Previous note"},"after":{"note":"Recovery test shift"}},"related":[]}');
        """)
        source["MIA_BACKUP_KEY"] = key
        compose(SOURCE, source, "up", "--no-build", "-d", "--wait", "app")
        source_browser = browser(18180)
        login(source_browser)
        dates = check(lambda: json.loads(source_browser("/api/admin/backups"))["dates"])
        path = "/api/admin/backups/" + dates[0]
        status({401, 403}, lambda: browser(18180)(path))
        archive = source_browser(path)
        assert archive.startswith(b"MIAB") and b"Recovery test" not in archive

        compose(TARGET, target, "up", "--no-build", "-d", "--wait")
        provision(TARGET, target)
        check(lambda: urlopen("http://127.0.0.1:18181/actuator/health", timeout=3).read())
        target_browser = browser(18181)
        login(target_browser)
        status({403}, lambda: restore(target_browser, archive, csrf=False))
        corrupt = archive[:-1] + bytes([archive[-1] ^ 1])
        status({422}, lambda: restore(target_browser, corrupt))
        assert sql(TARGET, target, "SELECT count(*) FROM family_member") == "0"
        if os.environ.get("MIA_BACKUP_BROWSER") == "1":
            with tempfile.TemporaryDirectory() as directory:
                archive_file = Path(directory) / "recovery.miab"
                archive_file.write_bytes(archive)
                subprocess.run(["node", "frontend/e2e/restore-backup.mjs", "http://localhost:18181", str(archive_file)],
                               env={**os.environ, "MIA_BACKUP_TEST_USER": USER, "MIA_BACKUP_TEST_PASSWORD": PASSWORD},
                               check=True)
        else:
            restore(target_browser, archive)
        status({409}, lambda: restore(target_browser, archive))
        assert sql(TARGET, target, "SELECT title FROM caregiver_vacation") == "Recovery test vacation"
        assert sql(TARGET, target, "SELECT interval_weeks FROM care_shift") == "2"
        assert sql(TARGET, target, "SELECT reminder_time FROM reminder_preference") == "18:30:00"
        assert json.loads(target_browser("/api/admin/session"))["username"] == USER
        history = json.loads(target_browser("/api/admin/history/afca8f4a-6a47-4c60-a40c-1f5dd3664714"))
        assert history["event"]["before"]["note"] == "Previous note"
        assert history["event"]["after"]["note"] == "Recovery test shift"
        print("Verified signed backup download, staged recovery, authorization, and admin access.")
    finally:
        for project, env in ((TARGET, target), (SOURCE, source)):
            compose(project, env, "down", "--volumes")


if __name__ == "__main__":
    main()
