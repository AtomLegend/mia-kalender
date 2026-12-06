#!/usr/bin/env bash
set -euo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
unset APP_IMAGE

image=${1:-}
if [[ ! $image =~ ^ghcr\.io/[a-z0-9_.-]+/[a-z0-9_.-]+@sha256:[a-f0-9]{64}$ ]]; then
  echo 'Provide the GHCR image with its sha256 digest.' >&2
  exit 2
fi

exec 9>.deploy.lock
flock -n 9
release=$(mktemp .release.XXXXXXXX)
trap 'rm -f -- "$release"' EXIT
printf 'APP_IMAGE=%s\n' "$image" > "$release"

compose() {
  local configuration=$1
  shift
  docker compose -p mia-kalender --env-file .env --env-file "$configuration" "$@"
}

compose "$release" pull app
if [[ -f .release.env ]]; then
  mkdir -p backups
  backup=$(mktemp "backups/mia-$(date -u +%Y%m%dT%H%M%SZ).XXXXXX.dump")
  if ! compose .release.env exec -T db pg_dump -Fc -U mia -d mia > "$backup"; then
    rm -f -- "$backup"
    echo 'Database backup failed. The running release was preserved.' >&2
    exit 1
  fi
fi

if ! compose "$release" up -d --wait --wait-timeout 120; then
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
