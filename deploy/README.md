# Deploy Mia Kalender

The GitHub workflow deploys an image that passed CI on `main`. The image built by the hosted Linux runner targets Linux amd64. The deployment target needs Docker Engine, Compose v2, Bash, and `flock`.

## Prepare the server

1. Use the `kalender-deploy` account for SSH deployments. Install the workflow's public SSH key for this account, give it access to Docker, and create `/opt/mia-kalender/deploy` with write access for the account.
2. The workflow installs `release.sh` and `compose.yaml` from its `main` checkout on each run. On a fresh installation, deployment creates `.env` with mode `0600`, a generated database password, loopback port 8080, and `https://www.werhuetetmia.ch` as the public origin. It reuses an existing `.env`. Keep a protected copy so you can recover an existing database if the file is lost.
3. Point both `werhuetetmia.ch` and `www.werhuetetmia.ch` to the server. Configure Caddy to proxy both hostnames to the app, and set `PUBLIC_URL=https://www.werhuetetmia.ch` for generated invitations. Publish only the proxy ports, and keep PostgreSQL on the Compose network.
4. If GHCR requires credentials, sign in to `ghcr.io` as `kalender-deploy` using a read-only package credential.

On the server, use this site block in `/etc/caddy/Caddyfile`. Use the port from `APP_PORT` if it differs from 8080.

```caddyfile
werhuetetmia.ch, www.werhuetetmia.ch {
    reverse_proxy 127.0.0.1:8080 {
        header_up -Forwarded
    }
}
```

Validate the file with `sudo caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile` and apply it with `sudo systemctl reload caddy`. Once Caddy obtains the certificates, check that both HTTPS hostnames return `{"status":"UP"}` from `/actuator/health`.

## Configure GitHub Actions

In the repository's **Settings → Environments → production**, add the values below. If the repository is private on GitHub Free, create them under **Settings → Secrets and variables → Actions** instead. Use the **Variables** tab for `DEPLOY_HOST` and the **Secrets** tab for the SSH credentials.

| Name | Type | Value |
| --- | --- | --- |
| `DEPLOY_HOST` | Variable | SSH hostname or IPv4 address |
| `DEPLOY_KEY` | Secret | The complete private SSH key, with no passphrase, whose public key is installed for `kalender-deploy` |
| `DEPLOY_KNOWN_HOSTS` | Secret | A verified known-hosts line beginning with the same hostname or IP as `DEPLOY_HOST` |

In a trusted server session, run this command with the exact value of `DEPLOY_HOST`. Paste the full output line into `DEPLOY_KNOWN_HOSTS`.

```sh
sudo awk -v host='YOUR_DEPLOY_HOST' '{ print host, $1, $2 }' /etc/ssh/ssh_host_ed25519_key.pub
```

The workflow defaults to `kalender-deploy`. If `DEPLOY_USER` is already set in GitHub, update it to `kalender-deploy`.

Paste the private key into `DEPLOY_KEY` with its original line breaks and both key delimiters. If you use GitHub CLI and the key generated during setup, run `gh secret set DEPLOY_KEY --env production < ~/.ssh/mia-github-deploy`. Omit `--env production` when using repository-level secrets.

Select **Run workflow** in **Deploy to family server** on `main`. The workflow uses the commit selected by GitHub and resolves its CI-published image by digest. If CI has yet to publish it, wait for the publish job to succeed and start a new run. The script saves a database dump before updating an existing release and checks app health and the admin sign-in endpoints. If the candidate fails, it attempts to restart the previous image with its original Compose file.

## Set up the administrator

Before deploying the Spring Boot 4 release, tell family members that they will need to sign in again. Migration V3 clears existing browser sessions once. Family accounts, shifts, and unused invitations are retained.

The admin sign-in page is available after deployment. Verify that the HTTPS address in `PUBLIC_URL` works and that Caddy is the only public entry point to the app. Use the proxy block above so the login limiter receives the address that Caddy supplies. The app uses Tomcat's native forwarded-header handling in production.

On a fresh installation, set the administrator's password in an interactive server terminal. The release script loads the production configuration and the current image digest. If the account already exists, this command replaces its credentials and revokes its admin sessions. It prompts for the password twice.

```sh
/opt/mia-kalender/deploy/release.sh admin set-password operator
```

Open `/admin` on the HTTPS origin and sign in. Existing administrator credentials carry over between releases.

## Accounts and recovery

Family shift reminders use Web Push over the existing HTTPS origin. The app generates its persistent signing key in PostgreSQL on first use, so deployment needs no push key configured in GitHub or on the server. The application needs outbound HTTPS to the Apple and Google push providers. Keep database dumps private because they include the push signing key and device subscriptions.

From the deployment directory, prefix the account commands in the repository README with the two production configuration files:

```sh
docker compose -p mia-kalender --env-file .env --env-file .release.env run --rm app accounts invite oma-one
```

Keep protected copies of the database dumps outside the deployment host. Backups contain family information and authentication records. To roll back to an image that provides the admin endpoints and is compatible with the current schema, read the previous digest from `.previous-release.env` and pass it to `./release.sh`. For older images that do not provide the admin endpoints with the current configuration, restore the matching release script and Compose file as part of the older release recovery.

Once an every-two-weeks shift exists, an image from before migration V2 will display that shift as weekly. To return to a pre-V2 image, use the pre-upgrade backup and account for changes made since the backup.

Before returning to a Spring Boot 3 image, stop the app and clear `spring_session` and `admin_session` in PostgreSQL if migration V3 is present. The Spring Boot 3 image and the upgraded image use different serialized family session data. Keep admin access disabled on the rollback image and have users sign in again.

To recover from an incompatible migration or database failure, stop the app, choose the backup made immediately before the affected release, and restore it into an empty database or a disposable recovery database first. For an in-place restore during a maintenance window, the following command removes and recreates the objects in the dump and can overwrite changes made since the backup:

```sh
docker compose -p mia-kalender --env-file .env --env-file .release.env stop app
docker compose -p mia-kalender --env-file .env --env-file .release.env exec -T db \
  pg_restore --clean --if-exists --single-transaction -U mia -d mia < backups/selected.dump
```

Use the image from the recovered release. Revoke previously issued invitations and sessions for each account after restoring, since the dump can restore authentication records that were later used or revoked. Issue new invitations and confirm the agenda and a sample shift before reopening access.

## Optional monitoring

Follow [Monitoring.md](../Monitoring.md) to configure Grafana Cloud Free and enable filtered Caddy access logs. Normal app releases manage the Alloy collector once monitoring is configured.

## Daily backups and weekly email

Daily backups run at 03:00 Swiss time and are available under **Datenbanksicherungen** in the admin console. The app keeps seven Swiss calendar dates of daily backups in a private Docker volume and prunes older daily files after a successful backup. The weekly email contains the encrypted Sunday archive. Deployment snapshots are managed separately.

### One-time setup

Do this once on your Mac and in your browser. The calendar's normal deployment handles the server setup. Before step 4, the backup changes need to be on GitHub's `main` branch, with the **CI** run for those changes showing a green check.

#### 1. Make and save your recovery key

1. Start Docker on your Mac. If you use **Docker Desktop**, open it and wait for it to say Docker is running. If you use **Colima**, open Terminal, type `colima start`, and press **Return**.
2. Open **Terminal**. Type `cd` followed by a space, drag the **mia-kalender** project folder from Finder into Terminal, and press **Return**.
3. Paste the entire block below into Terminal and press **Return**. The first build can take a few minutes. Finder will then highlight the file **recovery.key**.

   ```sh
   (
     umask 077
     key_dir="$HOME/.mia-kalender-keys"
     mkdir -p "$key_dir" || exit 1
     if [ ! -e "$key_dir/recovery.key" ]; then
       docker build -t mia-kalender:backup-tools . || exit 1
       recovery_key="$(docker run --rm mia-kalender:backup-tools backup generate-key)" || exit 1
       [ -n "$recovery_key" ] || exit 1
       (set -C; printf '%s\n' "$recovery_key" > "$key_dir/recovery.key") || exit 1
     fi
     [ -s "$key_dir/recovery.key" ] && open -R "$key_dir/recovery.key"
   )
   ```

4. Open **recovery.key** with **TextEdit**. It contains one long line that unlocks the backups. Save that line as a secure note in your password manager. You will also paste it into GitHub in step 3. Keep your copy separate from the backup emails, and reuse it if you rebuild the server.

#### 2. Set up the sender in Resend

1. Create a free Resend account. Open **Domains → Add domain**. Use a subdomain you control, such as `mail.werhuetetmia.ch`.
2. Resend will show records to add to your domain's **DNS** settings. Open the site where you manage DNS for `werhuetetmia.ch`, find **DNS records** or **DNS settings**, and add the rows Resend displays. Copy the record type, name, and value for each row. Leave the existing website records in place.
3. Return to Resend and click **Verify DNS Records**. Wait until the domain is marked **Verified**. If verification is pending, check the copied records and try again after the changes have had time to take effect.
4. Open **API Keys → Create API Key**, name it `Mia Kalender backup`, choose **Sending access**, and select the verified domain if Resend offers a domain selector. Copy the key when Resend displays it. For the example domain above, your sending address will be `backups@mail.werhuetetmia.ch`. Your existing inbox is the receiving address. [Resend domain verification](https://resend.com/docs/dashboard/domains/introduction) · [Resend sending access](https://resend.com/changelog/new-api-key-permissions)

#### 3. Save the settings in GitHub

1. Open your Mia Kalender repository on GitHub. Go to **Settings → Environments → production**. In **Environment secrets**, click **Add secret**. If you previously saved `DEPLOY_KEY` under **Settings → Secrets and variables → Actions**, go there instead and choose **New repository secret**.
2. Enter **BACKUP_SETUP** in the **Name** field.
3. Paste the full block below into the **Secret** field. Replace the four example values, keeping the quotation marks and commas.

   ```json
   {
     "key": "PASTE_THE_LINE_FROM_RECOVERY_KEY_HERE",
     "mail_token": "PASTE_YOUR_RESEND_KEY_HERE",
     "mail_from": "backups@mail.werhuetetmia.ch",
     "mail_to": "your-email@example.com"
   }
   ```

   Use the line from **recovery.key** for `key`, the key copied from Resend for `mail_token`, the address on your verified sending domain for `mail_from`, and your own inbox address for `mail_to`.
4. Click **Add secret**. This saves the settings used by the deployment. [GitHub Actions secrets](https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/use-secrets)

#### 4. Turn backups on and check them

1. In your GitHub repository, open **Actions → Deploy to family server → Run workflow**. Select **main**, leave **Enable backup import for a fresh installation** unchecked, and click **Run workflow**. Wait for the green check.
2. If Grafana is already connected, open **Actions → Set up monitoring → Run workflow** and run it on **main**. This adds the backup history and failure email rules. In Grafana, open the **Mia Kalender health** dashboard and look for **Backup and weekly email job history**. If Grafana still needs setup, follow [Monitoring.md](../Monitoring.md).
3. Sign in at the calendar's **/admin** page. Look for **Datenbanksicherungen** and download the first backup to confirm it is available. If you deployed after 03:00 Swiss time, check again after a few minutes. If you deployed before 03:00, check after the job runs.
4. After Sunday's backup, look for an email titled **Mia Kalender backup** with the date and a `.miab` attachment. Check your spam folder if it has been marked as junk. Keep **recovery.key** in your password manager for a future rebuild. [Running GitHub Actions workflows](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow)

The email attachment limit defaults to 15 MiB before email encoding. If delivery fails, Grafana reports the failure and the backup remains available for download in the admin console.

### Restore after a rebuild

1. Deploy into a fresh database. Keep the same recovery bundle in `BACKUP_SETUP` and select **Enable backup import for a fresh installation** in the deployment workflow.
2. Set the new installation's administrator password using [the admin setup](#set-up-the-administrator), then sign in at `/admin`.
3. Open **Sicherung importieren**, select the `.miab` attachment or an archive from the admin download, re-enter the administrator password, and confirm. Use an app release with the same database migration version as the archive, then upgrade normally if needed. Check the family accounts, shifts, vacations, and reminder settings.
4. Deploy again with restore mode cleared. Issue fresh invitations and have caregivers re-enable notifications on their devices.

The browser import is for fresh installations. For command-line recovery, extract the archive into a private directory using a build of the backup-enabled image. Set `MIA_BACKUP_KEY` in your shell from your protected recovery bundle, then run:

```sh
docker run --rm --user "$(id -u):$(id -g)" -e MIA_BACKUP_KEY \
  -v "$PWD:/recovery" mia-kalender:backup-tools \
  backup extract /recovery/backup.miab /recovery/backup.dump
```

The extracted dump is plaintext. Use `pg_restore --list backup.dump` to inspect it and follow the database recovery steps above in a disposable database first. A full command-line restore brings back authentication and notification records from the backup. Apply the existing account recovery steps before exposing that database.
