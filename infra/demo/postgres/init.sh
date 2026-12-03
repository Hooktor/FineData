#!/usr/bin/env bash
(
    set -euo pipefail
    export P7_READER_PASSWORD
    P7_READER_PASSWORD=$(cat /run/secrets/p7-postgres-reader)
    count=${FINEDATA_DEMO_CUSTOMERS}
    [[ $count =~ ^[1-9][0-9]{0,5}$ && $count -le 500000 ]]
    psql --set ON_ERROR_STOP=1 --set "customer_count=$count" --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -f /opt/finedata/seed.sql
)
