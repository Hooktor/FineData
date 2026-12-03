#!/usr/bin/env bash
set -euo pipefail
count=$FINEDATA_DEMO_CUSTOMERS
database=${FINEDATA_DEMO_DATABASE:-FineDataDemo}
case "$database" in
    FineDataDemo) ;;
    FineDataBenchSmall) count=3334 ;;
    FineDataBenchMedium) count=33334 ;;
    FineDataBenchLarge) count=333334 ;;
    FineDataIcebergDemo) count=120 ;;
    *) echo "Unknown demonstration dataset" >&2; exit 1 ;;
esac
reader=$(cat /run/secrets/demo-sqlserver-reader)
[[ $count =~ ^[0-9]{1,6}$ && 10#$count -ge 1 && 10#$count -le 500000 ]]
[[ $reader =~ ^[A-Za-z0-9!_-]{16,100}$ ]]
export SQLCMDPASSWORD
SQLCMDPASSWORD=$(cat /run/secrets/demo-sqlserver-admin)
/opt/mssql-tools18/bin/sqlcmd -S demo-sqlserver -U sa -C -b -l 10 -r 1 -i /demo/seed.sql \
    -v "CustomerCount=$count" "ReaderPassword=$reader" "DemoDatabase=$database"

if [[ $database == FineDataIcebergDemo ]]; then
    /opt/mssql-tools18/bin/sqlcmd -S demo-sqlserver -U sa -C -b -l 10 -r 1 -i /demo/iceberg.sql
fi
