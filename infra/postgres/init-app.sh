#!/usr/bin/env bash
set -euo pipefail

export PGHOST=postgres PGCONNECT_TIMEOUT=5 PGOPTIONS='-c statement_timeout=15000'
export PGPASSWORD FINEDATA_PASSWORD
PGPASSWORD=$(cat /run/secrets/postgres_admin)
FINEDATA_PASSWORD=$(cat /run/secrets/finedata-db-password)
test -n "$FINEDATA_PASSWORD"

psql -X -q -v ON_ERROR_STOP=1 -U postgres -d postgres <<'SQL'
\getenv app_password FINEDATA_PASSWORD
SELECT format('CREATE ROLE finedata LOGIN PASSWORD %L', :'app_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'finedata')
\gexec
SELECT 'CREATE DATABASE finedata OWNER finedata'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'finedata')
\gexec
DO $check$
BEGIN
    IF NOT EXISTS (
        SELECT FROM pg_database WHERE datname = 'finedata'
        AND datdba = 'finedata'::regrole
    ) THEN
        RAISE EXCEPTION 'Unexpected owner for finedata';
    END IF;
END
$check$;
REVOKE CONNECT ON DATABASE finedata FROM PUBLIC;
SQL

PGPASSWORD="$FINEDATA_PASSWORD" psql -X -qAt -v ON_ERROR_STOP=1 \
    -U finedata -d finedata -c 'SELECT 1' >/dev/null
