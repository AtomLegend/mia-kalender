# Deploy Mia Kalender

The GitHub workflow deploys an image that passed CI on `main`. The image built by the hosted Linux runner targets Linux amd64. The deployment target needs Docker Engine, Compose v2, Bash, and `flock`.

## Prepare the server

1. Use the `kalender-deploy` account for SSH deployments. Install the workflow's public SSH key for this account and give it access to Docker and `/opt/mia-kalender/deploy`. Preserve the executable bit of `release.sh`.
2. Create `/opt/mia-kalender/deploy/.env` with mode `0600`. Set `DB_PASSWORD` to a strong database secret, `APP_PORT` to a free loopback port, and `PUBLIC_URL` to the public HTTPS origin.
3. Point your domain to the server and configure the HTTPS proxy to forward to that loopback port. For example, a Caddy site block can use `reverse_proxy 127.0.0.1:8080`. Publish only the proxy port, and keep PostgreSQL on the Compose network.
4. If GHCR requires credentials, sign in to `ghcr.io` as `kalender-deploy` using a read-only package credential.

## Configure GitHub Actions

In the repository's **Settings → Environments → production**, add the values below. If the repository is private on GitHub Free, create them under **Settings → Secrets and variables → Actions** instead. Use the **Variables** tab for `DEPLOY_HOST` and the **Secrets** tab for the SSH credentials.

| Name | Type | Value |
| --- | --- | --- |
| `DEPLOY_HOST` | Variable | SSH hostname or IPv4 address |
| `DEPLOY_KEY` | Secret | The private SSH key whose public key is installed for `kalender-deploy` |
| `DEPLOY_KNOWN_HOSTS` | Secret | A verified known-hosts line beginning with the same hostname or IP as `DEPLOY_HOST` |

Obtain the host key through a trusted channel. The workflow defaults to `kalender-deploy`. If `DEPLOY_USER` is already set in GitHub, update it to `kalender-deploy`.

Run **Deploy to family server** from `main` and enter the full SHA of a commit published by CI. The script pulls by digest, saves a database dump before updating an existing release, waits for health, and attempts to restart the previous image if the candidate fails. Check `https://your-domain/actuator/health` and sign in from a phone once DNS and TLS are ready.

## Accounts and recovery

From the deployment directory, prefix the account commands in the repository README with the two production configuration files:

```sh
docker compose -p mia-kalender --env-file .env --env-file .release.env run --rm app accounts invite oma-one
```

Keep protected copies of the database dumps outside the deployment host. Backups contain family information and authentication records. To roll back the application when the schema is compatible, read the previous digest from `.previous-release.env` and pass it to `./release.sh`.

Once an every-two-weeks shift exists, an image from before migration V2 will display that shift as weekly. To return to a pre-V2 image, use the pre-upgrade backup and account for changes made since the backup.

To recover from an incompatible migration or database failure, stop the app, choose the backup made immediately before the affected release, and restore it into an empty database or a disposable recovery database first. For an in-place restore during a maintenance window, the following command removes and recreates the objects in the dump and can overwrite changes made since the backup:

```sh
docker compose -p mia-kalender --env-file .env --env-file .release.env stop app
docker compose -p mia-kalender --env-file .env --env-file .release.env exec -T db \
  pg_restore --clean --if-exists --single-transaction -U mia -d mia < backups/selected.dump
```

Use the image from the recovered release. Revoke previously issued invitations and sessions for each account after restoring, since the dump can restore authentication records that were later used or revoked. Issue new invitations and confirm the agenda and a sample shift before reopening access.
