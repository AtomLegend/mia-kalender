# Deploy Mia Kalender

The GitHub workflow deploys an image that passed CI on `main`. The image built by the hosted Linux runner targets Linux amd64. The deployment target needs Docker Engine, Compose v2, Bash, and `flock`.

## Prepare the server

1. Use the `kalender-deploy` account for SSH deployments. Install the workflow's public SSH key for this account and give it access to Docker and `/opt/mia-kalender/deploy`. Preserve the executable bit of `release.sh`.
2. Install the current `deploy/release.sh` and `deploy/compose.yaml` in `/opt/mia-kalender/deploy/`. On a fresh installation, deployment creates `.env` with mode `0600`, a generated database password, loopback port 8080, and `https://www.werhuetetmia.ch` as the public origin. It reuses an existing `.env`. Keep a protected copy so you can recover an existing database if the file is lost.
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

Run **Deploy to family server** from `main` and enter the full SHA of a commit published by CI. The script pulls by digest, saves a database dump before updating an existing release, waits for health, and attempts to restart the previous image if the candidate fails. Check `https://your-domain/actuator/health` and sign in from a phone once DNS and TLS are ready.

## Enable the admin page

Before deploying the Spring Boot 4 release, tell family members that they will need to sign in again. Migration V3 clears existing browser sessions once. Family accounts, shifts, and unused invitations are retained.

Install the updated production `compose.yaml` and deploy the new image with **Admin page access** set to `disable`. Verify that the HTTPS address in `PUBLIC_URL` works and that Caddy is the only public entry point to the app. Use the proxy block above so the login limiter receives the address that Caddy supplies. The app uses Tomcat's native forwarded-header handling in production.

Set the administrator's password in an interactive server terminal. The release script loads the production configuration and the current image digest. If the account already exists, this command replaces its credentials and revokes its admin sessions. It prompts for the password twice.

```sh
/opt/mia-kalender/deploy/release.sh admin set-password operator
```

Run **Deploy to family server** again with the same commit and set **Admin page access** to `enable`. Open `/admin` on the HTTPS origin. Use `disable` to turn off the page or leave `keep` selected on routine deployments. Keep the password in your password manager.

## Accounts and recovery

From the deployment directory, prefix the account commands in the repository README with the two production configuration files:

```sh
docker compose -p mia-kalender --env-file .env --env-file .release.env run --rm app accounts invite oma-one
```

Keep protected copies of the database dumps outside the deployment host. Backups contain family information and authentication records. To roll back the application when the schema is compatible, read the previous digest from `.previous-release.env` and pass it to `./release.sh`.

Once an every-two-weeks shift exists, an image from before migration V2 will display that shift as weekly. To return to a pre-V2 image, use the pre-upgrade backup and account for changes made since the backup.

Before returning to a Spring Boot 3 image, stop the app and clear `spring_session` and `admin_session` in PostgreSQL if migration V3 is present. The Spring Boot 3 image and the upgraded image use different serialized family session data. Keep admin access disabled on the rollback image and have users sign in again.

To recover from an incompatible migration or database failure, stop the app, choose the backup made immediately before the affected release, and restore it into an empty database or a disposable recovery database first. For an in-place restore during a maintenance window, the following command removes and recreates the objects in the dump and can overwrite changes made since the backup:

```sh
docker compose -p mia-kalender --env-file .env --env-file .release.env stop app
docker compose -p mia-kalender --env-file .env --env-file .release.env exec -T db \
  pg_restore --clean --if-exists --single-transaction -U mia -d mia < backups/selected.dump
```

Use the image from the recovered release. Revoke previously issued invitations and sessions for each account after restoring, since the dump can restore authentication records that were later used or revoked. Issue new invitations and confirm the agenda and a sample shift before reopening access.
