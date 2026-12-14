#!/usr/bin/env bash
set -euo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
unset APP_IMAGE

compose() {
  local configuration=$1
  shift
  if [[ "$configuration" == .release.env && -f "${PREVIOUS_COMPOSE_FILE:-}" ]]; then
    docker compose -p mia-kalender --project-directory "$PWD" -f "$PREVIOUS_COMPOSE_FILE" \
      --env-file .env --env-file "$configuration" "$@"
    return
  fi
  docker compose -p mia-kalender --env-file .env --env-file "$configuration" "$@"
}

image=${1:-}
if [[ "$image" == admin ]]; then
  if [[ ! -f .env || ! -f .release.env ]]; then
    echo 'The production configuration is incomplete. Deploy a release before setting up the administrator.' >&2
    exit 2
  fi
  exec 9>.deploy.lock
  flock -n 9
  shift
  compose .release.env run --rm -e JAVA_TOOL_OPTIONS= app admin "$@"
  exit
fi
if [[ "$image" == deploy ]]; then
  shift
  image=${1:-}
fi

if [[ ! $image =~ ^ghcr\.io/[a-z0-9_.-]+/[a-z0-9_.-]+@sha256:[a-f0-9]{64}$ ]]; then
  echo 'Provide the GHCR image with its sha256 digest.' >&2
  exit 2
fi
exec 9>.deploy.lock
flock -n 9
release=$(mktemp .release.XXXXXXXX)
environment=''
cleanup() {
  rm -f -- "$release"
  if [[ -n "$environment" ]]; then rm -f -- "$environment"; fi
}
trap cleanup EXIT

if [[ ! -f .env ]]; then
  volumes=$(docker volume ls --filter name=mia-kalender_pgdata --format '{{.Name}}')
  if [[ -e .env || -L .env || -e .release.env || -e .previous-release.env ]] ||
      grep -Fxq 'mia-kalender_pgdata' <<< "$volumes"; then
    echo 'Production .env is missing or unusable for an existing installation. Restore the original file before deploying.' >&2
    exit 1
  fi
  environment=$(mktemp .env.XXXXXXXX)
  password=$(od -An -N32 -tx1 /dev/urandom | tr -d '[:space:]')
  [[ "$password" =~ ^[a-f0-9]{64}$ ]]
  printf 'DB_PASSWORD=%s\nPUBLIC_URL=https://www.werhuetetmia.ch\nAPP_PORT=8080\n' "$password" > "$environment"
  mv -- "$environment" .env
  environment=''
fi

printf 'APP_IMAGE=%s\n' "$image" > "$release"

compose "$release" pull app
if [[ -s monitoring/.ingest.env ]] &&
    [[ $(docker image inspect --format '{{ index .Config.Labels "ch.miakalender.otel-agent" }}' "$image") == true ]]; then
  printf 'MIA_JAVA_TOOL_OPTIONS=-javaagent:/app/otel-agent.jar\n' >> "$release"
fi

if [[ -f .release.env ]]; then
  mkdir -p backups
  backup=$(mktemp "backups/mia-$(date -u +%Y%m%dT%H%M%SZ).XXXXXX.dump")
  if ! compose .release.env exec -T db pg_dump -Fc -U mia -d mia > "$backup"; then
    rm -f -- "$backup"
    echo 'Database backup failed. The running release was preserved.' >&2
    exit 1
  fi
fi

start_release() {
  compose "$release" up -d --wait --wait-timeout 120 || return
  local statuses
  if ! statuses="$(compose "$release" exec -T app curl \
    --fail --fail-early --silent --show-error --max-time 10 --write-out '%{response_code}\n' \
    --output /dev/null http://127.0.0.1:8080/admin \
    --output /dev/null http://127.0.0.1:8080/api/admin/csrf)" ||
    [[ "$statuses" != $'200\n200' ]]; then
    echo 'The admin sign-in page or its API is unavailable.' >&2
    return 1
  fi
  echo 'Verified the admin sign-in page and API.'
}

if ! start_release; then
  echo 'Release health check failed. See the app logs and the restore section of the runbook.' >&2
  compose "$release" logs --tail=80 app || true
  if [[ -f .release.env ]]; then
    compose .release.env up -d --wait --wait-timeout 120 || true
  fi
  exit 1
fi

if [[ -f .release.env ]]; then
  cp -- .release.env .previous-release.env
fi
mv -- "$release" .release.env

if [[ -s monitoring/.ingest.env ]] && ! timeout 60 docker compose -p mia-monitoring \
  --env-file monitoring/.ingest.env -f monitoring/compose.yaml up -d --force-recreate; then
  echo 'Warning: the monitoring collector could not be updated. The application release is active.' >&2
fi
