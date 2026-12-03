#!/usr/bin/env bash
set -euo pipefail
admin=$(cat /run/secrets/rustfs_admin)
writer=$(cat /run/secrets/rustfs_iceberg_writer)
[[ $admin =~ ^[0-9a-fA-F]{64}$ && $writer =~ ^[0-9a-fA-F]{64}$ ]]
export RC_HOST_local="http://finedata-admin:$admin@rustfs:9000"
rc mb --ignore-existing local/finedata-iceberg >/dev/null
if ! rc admin user info local/ finedata-iceberg-writer >/dev/null 2>&1; then
    rc admin user add local/ finedata-iceberg-writer "$writer" >/dev/null 2>&1 ||
        { echo 'Unable to provision Iceberg writer' >&2; exit 1; }
fi
attach() {
    local policy=$1 identity=$2
    rc admin policy create local/ "$policy" "/opt/finedata/$policy.json" >/dev/null
    if ! rc admin policy attach local/ "$policy" --user "$identity" >/dev/null 2>&1; then
        rc admin user info local/ "$identity" | grep -Fq "$policy"
    fi
}
attach iceberg-read-policy finedata-reader
attach iceberg-write-policy finedata-iceberg-writer
RC_HOST_verify="http://finedata-iceberg-writer:$writer@rustfs:9000" \
    rc ls verify/finedata-iceberg/tables/ >/dev/null
echo 'Iceberg RustFS identities configured'
