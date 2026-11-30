#!/usr/bin/env bash
set -euo pipefail

password=$(cat /run/secrets/hive_db)
s3_secret=$(cat /run/secrets/rustfs_reader)
[[ $password =~ ^[0-9a-fA-F]{64}$ && $s3_secret =~ ^[0-9a-fA-F]{64}$ ]]
umask 077
export HIVE_CONF_DIR=/run/hive-conf
export HADOOP_CLIENT_OPTS="${HADOOP_CLIENT_OPTS:-} -Xms128m -Xmx512m"
sed -e "s/__HIVE_PASSWORD__/$password/" -e "s/__S3_READER_SECRET__/$s3_secret/" \
    /opt/finedata/hive-site.xml > "$HIVE_CONF_DIR/hive-site.xml"
unset password s3_secret

if ! "$HIVE_HOME/bin/schematool" -dbType postgres -info > /tmp/hive-schema-info 2>&1; then
    if ! grep -Fq 'relation "VERSION" does not exist' /tmp/hive-schema-info; then
        echo 'Cannot inspect the PostgreSQL metastore schema' >&2
        exit 1
    fi
    "$HIVE_HOME/bin/schematool" -dbType postgres -initSchema > /tmp/hive-schema-init 2>&1 ||
        { echo 'Cannot initialize the PostgreSQL metastore schema' >&2; exit 1; }
    rm -f /tmp/hive-schema-init
fi
"$HIVE_HOME/bin/schematool" -dbType postgres -validate > /tmp/hive-schema-validation 2>&1 ||
    { echo 'PostgreSQL metastore schema validation failed' >&2; exit 1; }
rm -f /tmp/hive-schema-validation
rm -f /tmp/hive-schema-info
echo 'Hive Metastore schema validated'
export METASTORE_PORT=9083
exec "$HIVE_HOME/bin/start-metastore"
