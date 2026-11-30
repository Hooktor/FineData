#!/usr/bin/env bash
set -euo pipefail

admin=$(cat /run/secrets/rustfs_admin)
token=$(cat /run/secrets/rustfs-ingestion)
[[ $admin =~ ^[0-9a-fA-F]{64}$ && $token =~ ^[0-9a-fA-F]{64}$ ]]
export RC_HOST_local="http://finedata-admin:$admin@rustfs:9000"
if ! rc admin user info local/ finedata-ingestion >/dev/null 2>&1; then
    rc admin user add local/ finedata-ingestion "$token" >/dev/null 2>&1 ||
        { echo "Unable to provision the RustFS ingestion identity" >&2; exit 1; }
fi
rc admin policy create local/ ingestion-policy /opt/finedata/ingestion-policy.json >/dev/null
if ! rc admin policy attach local/ ingestion-policy --user finedata-ingestion >/dev/null 2>&1; then
    rc admin user info local/ finedata-ingestion | grep -Fq 'ingestion-policy'
fi
RC_HOST_verify="http://finedata-ingestion:$token@rustfs:9000" \
    rc ls verify/finedata-lake/ingestion/ >/dev/null
echo 'RustFS ingestion identity verified'
