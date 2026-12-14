#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ $EUID == 0 ]] || { echo 'Run this once with sudo on the Caddy host.' >&2; exit 1; }
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"

config=/etc/caddy/Caddyfile
snippet=/etc/caddy/mia-monitoring.caddy
[[ -f "$config" && ! -L "$config" && ! -L "$snippet" ]]
exec 9>/run/lock/mia-monitoring-caddy.lock
flock 9

stage=$(mktemp -d /etc/caddy/.mia-monitoring.XXXXXXXX)
trap 'rm -rf -- "$stage"' EXIT
python3 - "$config" "$stage/Caddyfile" <<'PY'
import re
import sys
from pathlib import Path

source, target = map(Path, sys.argv[1:])
text = source.read_text()
snippet = "import /etc/caddy/mia-monitoring.caddy"
host = "werhuetetmia.ch"
allowed = {host, "www." + host}
found = set()
updated = []
inside = False
for line in text.splitlines():
    if not inside and line and not line[0].isspace() and line.endswith("{"):
        addresses = set(re.split(r"[\s,]+", line[:-1].strip()))
        addresses = {value.removeprefix("https://") for value in addresses}
        if addresses & allowed:
            if not addresses <= allowed or addresses & found:
                sys.exit("Unsupported Caddy site addresses. See Monitoring.md for manual integration.")
            if not found:
                updated.extend((snippet, ""))
            found |= addresses
            inside = True
            updated.extend((line, "    import mia_monitoring"))
            continue
    if inside and line.strip() == "import mia_monitoring":
        continue
    if inside and re.match(r"^log(?:\s|$)", line.strip()):
        sys.exit("The family site already configures access logging. See Monitoring.md.")
    if inside and line == "}":
        inside = False
    if line.strip() != snippet:
        updated.append(line)
if found != allowed or inside:
    sys.exit("Both family hostnames must have explicit site blocks. See Monitoring.md.")
target.write_text("\n".join(updated) + "\n")
PY

# Use the service account so log ownership and file modes can be checked before reload.
install -d -m 0750 -o caddy -g caddy /var/log/mia-kalender
install -m 0644 caddy-monitoring.caddy "$stage/snippet"
cp -p -- "$config" "$stage/original"
if [[ -f "$snippet" ]]; then cp -p -- "$snippet" "$stage/original-snippet"; fi
chmod --reference="$config" "$stage/Caddyfile"
chown --reference="$config" "$stage/Caddyfile"
restore() {
  cp -p -- "$stage/original" "$config"
  if [[ -f "$stage/original-snippet" ]]; then
    cp -p -- "$stage/original-snippet" "$snippet"
  else
    rm -f -- "$snippet"
  fi
}
rollback=0
cleanup() {
  if (( rollback )); then restore; fi
  rm -rf -- "$stage"
}
trap cleanup EXIT
backup=$(mktemp /etc/caddy/Caddyfile.mia-backup.XXXXXXXX)
cp -- "$config" "$backup"
if [[ -f "$stage/original-snippet" ]]; then
  cp -- "$stage/original-snippet" "$backup.snippet"
fi
rollback=1
mv -fT -- "$stage/snippet" "$snippet"
mv -fT -- "$stage/Caddyfile" "$config"
if ! runuser -u caddy -- caddy validate --config "$config" --adapter caddyfile; then
  echo 'Validation failed. The previous Caddy configuration is restored.' >&2
  exit 1
fi
if ! systemctl reload caddy; then
  restore
  rollback=0
  systemctl reload caddy
  exit 1
fi
rollback=0
printf 'Caddy monitoring is active. Previous configuration: %s\n' "$backup"
