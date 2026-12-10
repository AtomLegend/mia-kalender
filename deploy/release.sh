#!/usr/bin/env bash
set -euo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
unset APP_IMAGE ADMIN_ENABLED

compose() {
  local configuration=$1
  shift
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
  compose .release.env run --rm app admin "$@"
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
admin_mode=${2:-keep}
case "$admin_mode" in
  keep|enable|disable) ;;
  *) echo 'Choose keep, enable, or disable for admin access.' >&2; exit 2 ;;
esac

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
case "$admin_mode" in
  enable) printf 'ADMIN_ENABLED=true\n' >> "$release" ;;
  disable) printf 'ADMIN_ENABLED=false\n' >> "$release" ;;
  keep)
    if [[ -f .release.env ]]; then
      grep -Ex 'ADMIN_ENABLED=(true|false)' .release.env >> "$release" || [[ $? == 1 ]]
    fi
    ;;
esac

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

start_release() {
  compose "$release" up -d --wait --wait-timeout 120 || return
  if grep -Fxq 'ADMIN_ENABLED=true' "$release"; then
    if ! compose "$release" exec -T app curl --fail --fail-early --silent --show-error --max-time 10 \
      --output /dev/null http://127.0.0.1:8080/admin \
      --output /dev/null http://127.0.0.1:8080/api/admin/csrf; then
      echo 'Admin access was enabled for this release, but the sign-in page or its API is unavailable.' >&2
      return 1
    fi
    echo 'Verified the admin sign-in page and API.'
  fi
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
