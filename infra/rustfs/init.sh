#!/usr/bin/env bash
set -euo pipefail

secret() {
    local value
    value=$(cat "/run/secrets/rustfs_$1")
    [[ $value =~ ^[0-9a-fA-F]{64}$ ]]
    printf '%s' "$value"
}

export RC_HOST_local="http://finedata-admin:$(secret admin)@rustfs:9000"
rc mb --ignore-existing local/finedata-lake >/dev/null

provision() {
    local identity=$1 policy=$2 token
    token=$(secret "$identity")
    if ! rc admin user info local/ "finedata-$identity" >/dev/null 2>&1; then
        rc admin user add local/ "finedata-$identity" "$token" >/dev/null 2>&1 ||
            { echo "Unable to provision the RustFS $identity identity" >&2; return 1; }
    fi
    rc admin policy create local/ "$policy" "/opt/finedata/$policy.json" >/dev/null
    if ! rc admin policy attach local/ "$policy" --user "finedata-$identity" >/dev/null 2>&1; then
        rc admin user info local/ "finedata-$identity" | grep -Fq "$policy"
    fi
    RC_HOST_verify="http://finedata-$identity:$token@rustfs:9000" \
        rc ls verify/finedata-lake/qualification/ >/dev/null
    echo "RustFS $identity identity verified"
}

provision reader trino-read-policy
provision writer qualification-write-policy
