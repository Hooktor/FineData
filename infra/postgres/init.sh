#!/usr/bin/env bash
set -euo pipefail

export PGHOST=postgres PGCONNECT_TIMEOUT=5 PGOPTIONS='-c statement_timeout=15000'
export PGPASSWORD
PGPASSWORD=$(cat /run/secrets/postgres_admin)
export HIVE_PASSWORD
HIVE_PASSWORD=$(cat /run/secrets/hive_db)
[[ $HIVE_PASSWORD =~ ^[0-9a-fA-F]{64}$ ]]

psql -X -q -v ON_ERROR_STOP=1 -U postgres -d postgres <<'SQL'
\getenv hive_password HIVE_PASSWORD
SELECT format('CREATE ROLE hive_metastore LOGIN PASSWORD %L', :'hive_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'hive_metastore')
\gexec
SELECT 'CREATE DATABASE hive_metastore OWNER hive_metastore'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'hive_metastore')
\gexec
DO $check$
BEGIN
    IF NOT EXISTS (
        SELECT FROM pg_database WHERE datname = 'hive_metastore'
        AND datdba = 'hive_metastore'::regrole
    ) THEN
        RAISE EXCEPTION 'Unexpected owner for hive_metastore';
    END IF;
END
$check$;
REVOKE CONNECT ON DATABASE hive_metastore FROM PUBLIC;
SQL

PGPASSWORD="$HIVE_PASSWORD" psql -X -qAt -v ON_ERROR_STOP=1 \
    -U hive_metastore -d hive_metastore -c 'SELECT 1' >/dev/null
