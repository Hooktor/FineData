#!/usr/bin/env bash
(
    set -euo pipefail
    count=${FINEDATA_DEMO_CUSTOMERS}
    [[ $count =~ ^[1-9][0-9]{0,5}$ && $count -le 500000 ]]
    reader=$(cat /run/secrets/p7-mysql-reader)
    [[ $reader =~ ^[A-Za-z0-9!_-]{16,100}$ ]]
    export MYSQL_PWD
    MYSQL_PWD=$(cat /run/secrets/p7-mysql-admin)
    {
        printf 'SET @customer_count = %s;\n' "$count"
        cat /opt/finedata/seed.sql
        printf "CREATE USER 'finedata_reader'@'%%' IDENTIFIED BY '%s';\n" "$reader"
        printf "GRANT SELECT ON finedata_demo.* TO 'finedata_reader'@'%%';\n"
    } | mysql --protocol socket --user root --default-character-set=utf8mb4 "$MYSQL_DATABASE"
)
