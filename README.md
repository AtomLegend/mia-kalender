# Mia Kalender

Gemeinsamer Betreuungskalender für die Familie. Die Agenda und Monatsansicht zeigen, wer wann die Betreuung übernimmt. Die Anmeldung erfolgt mit einem persönlichen Einladungslink oder QR-Code.

## Lokal starten

Install Docker with Compose v2, then configure a database password and start the stack.

```sh
cp .env.example .env
# Set DB_PASSWORD in .env before starting.
docker compose up --build --wait
```

Open http://localhost:8080. When changing the port, update both `APP_PORT` and `PUBLIC_URL` in `.env`. PostgreSQL data stays in the Compose volume across restarts and `docker compose down`. Adding `--volumes` deletes that data.

Create the family accounts once. The two parents and the four grandparents can all manage the calendar. Adding `--caregiver` makes an account selectable for shifts.

```sh
docker compose run --rm app accounts create parent-one 'Parent 1'
docker compose run --rm app accounts create parent-two 'Parent 2'
docker compose run --rm app accounts create oma-one 'Oma 1' --caregiver
docker compose run --rm app accounts create opa-one 'Opa 1' --caregiver
docker compose run --rm app accounts create oma-two 'Oma 2' --caregiver
docker compose run --rm app accounts create opa-two 'Opa 2' --caregiver
docker compose run --rm app accounts invite oma-one
```

The command prints a tappable link and terminal QR. Send the link privately or let the recipient scan the code on your screen. Each new invitation replaces the account’s previous invitation. Links expire in 48 hours and browser sessions in 90 days. On a phone, use a reachable HTTPS address in `PUBLIC_URL`. A link to `localhost` only works on the machine running the app.

To revoke a person’s existing browser sessions and unused invitations, run `docker compose run --rm app accounts revoke oma-one`. Issue a fresh invitation when they are ready to sign in again.

## Admin page

For the local Compose stack, provision the administrator in a terminal and open [the admin page](http://localhost:8080/admin).

```sh
docker compose run --rm app admin set-password operator
```

The command prompts for the password. The admin page lists family permissions and active sessions, creates accounts, displays invitation QR codes and links, and revokes access. For production, follow the [admin setup in the deployment runbook](deploy/README.md#set-up-the-administrator).

## Family reminders and sign-in renewal

Caregivers can open **Betreuungserinnerungen**, choose how many days before each shift to be reminded, and set a time in Switzerland. To receive reminders, enable them in the settings and select **Benachrichtigungen aktivieren** on each device. On iPhone and iPad, add Mia Kalender to the Home Screen and open it from there first. Use **Testbenachrichtigung** to check delivery.

In the final 21 days of a family session, the calendar shows an expiry warning. Generate a fresh code with **Neue Einladung** for that account in `/admin`. The family member can scan it from the warning and confirm to start a new 90-day sign-in on that device. After expiry, the same code can be scanned from the signed-out page.

## Local database access

From the repository root, open PostgreSQL while the Compose stack is running.

```sh
docker compose exec db psql -U mia -d mia
```

In `psql`, use `\dt` to list tables, `\d family_member` to inspect the account table, and `\q` to exit. These queries show accounts, shifts, and changes to individual occurrences.

```sql
SELECT id, display_name, caregiver FROM family_member ORDER BY id;

SELECT id, starts_at, ends_at, caregivers, weekly, interval_weeks, last_date
FROM care_shift ORDER BY starts_at;

SELECT series_id, slot, starts_at, ends_at, caregivers
FROM shift_exception ORDER BY slot;
```

`care_shift` stores one-off shifts and recurring series. For recurring shifts (`weekly = true`), `interval_weeks` is `1` for weekly and `2` for every two weeks. In `shift_exception`, `slot` is the original date of the occurrence, and a null `starts_at` indicates a cancellation.

Before editing, save a dated backup from your shell. The `backups/` directory is ignored by Git.

```sh
mkdir -p backups
(
  umask 077
  set -C
  docker compose exec -T db pg_dump -U mia -d mia -Fc \
    > "backups/mia-$(date +%Y%m%d-%H%M%S).dump"
)
```

To make an existing account selectable for shifts, replace `oma-one` with the ID from the account query and run this in `psql`.

```sql
BEGIN;
UPDATE family_member
SET caregiver = true
WHERE id = 'oma-one'
RETURNING id, display_name, caregiver;
```

Run `COMMIT;` if the returned row is correct, or `ROLLBACK;` to undo the change. After committing, reload the calendar to refresh the caregiver picker. Use the calendar to edit shifts so its recurrence, overlap, and concurrent-edit checks apply.

## Development

Use Java 21 and Node.js 22.

```sh
./gradlew check
npm --prefix frontend ci
npm --prefix frontend run check
npm --prefix frontend run build
```

The Kotlin integration tests use Docker via Testcontainers. To use an existing **disposable** PostgreSQL database, set `MIA_TEST_DATABASE_URL`, `MIA_TEST_DATABASE_USER`, and `MIA_TEST_DATABASE_PASSWORD`. The tests truncate their tables. For frontend hot reload, run `npm --prefix frontend run dev` with the API listening on port 8080.

GitHub CI builds and browser-tests the image and publishes passing `main` builds. For optional server deployment, follow the [deployment runbook](deploy/README.md).

## Monitoring

See [Monitoring.md](Monitoring.md) for Grafana Cloud setup, request inspection, alerts, and a local OpenTelemetry lab.

Daily encrypted database backups, the weekly backup email, and admin restore are documented in the [deployment runbook](deploy/README.md#daily-backups-and-weekly-email).

## Calendar history and device activity

In the admin console, open **Kalenderverlauf** to see who changed a shift or vacation and when. Open an entry to compare the old and new values. Recurring shifts show whether the change applied to a single date or to that and all following dates. The history starts when this feature is deployed, and compatible database backups include it.

Under **Familienkonten**, each active session lists its device label, last calendar activity, and expiry. Older sessions fill in their details when they return to the calendar. Some browsers provide a model such as Samsung Galaxy S25, while others provide a family such as iPhone. An idle tab does not update its last-seen time.
