#!/usr/bin/env bash
set -euo pipefail
umask 077
S3_READER_SECRET=$(cat /run/secrets/rustfs_reader)
iceberg_writer=$(cat /run/secrets/rustfs_iceberg_writer)
[[ $S3_READER_SECRET =~ ^[0-9a-fA-F]{64}$ && $iceberg_writer =~ ^[0-9a-fA-F]{64}$ ]]
export S3_READER_SECRET
cat > /tmp/finedata-iceberg-s3.json <<EOF
{"mappings":[
  {"user":"finedata-iceberg","prefix":"s3://finedata-iceberg/","accessKey":"finedata-iceberg-writer","secretKey":"$iceberg_writer"},
  {"user":"finedata-explorer","prefix":"s3://finedata-iceberg/","accessKey":"finedata-reader","secretKey":"$S3_READER_SECRET"}
]}
EOF
exec /usr/lib/trino/bin/launcher run --etc-dir /etc/trino
