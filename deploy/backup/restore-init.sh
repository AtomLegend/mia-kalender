#!/usr/bin/env bash
set -euo pipefail
psql --username "$POSTGRES_USER" --dbname postgres --set ON_ERROR_STOP=1 <<'SQL'
\getenv restore_password MIA_RESTORE_PASSWORD
CREATE ROLE mia_restore LOGIN PASSWORD :'restore_password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE mia_restore OWNER mia_restore;
REVOKE CONNECT ON DATABASE mia_restore FROM PUBLIC;
SQL
