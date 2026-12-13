#!/usr/bin/env bash
set -euo pipefail

log=$(mktemp)
trap 'rm -f -- "$log"' EXIT

for delay in 30 60 0; do
  if ./gradlew --no-daemon --console=plain "$@" 2>&1 | tee "$log"; then
    exit 0
  else
    status=$?
  fi
  if [[ "$delay" == 0 ]] || ! grep -Eq 'https://repo\.maven\.apache\.org/maven2/.*Received status code 429' "$log"; then
    exit "$status"
  fi
  printf 'Maven Central rate limited dependency downloads. Retrying Gradle in %ss.\n' "$delay"
  sleep "$delay"
done
