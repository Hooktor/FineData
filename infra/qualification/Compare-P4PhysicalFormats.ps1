param([string] $Docker='docker', [string] $TrinoContainer='finedata-p1-qualified-trino-1',
      [string] $P4Evidence='local-data/p4-qualification/evidence.json')
$ErrorActionPreference='Stop'
$evidence=Get-Content -Encoding utf8 -Raw -LiteralPath $P4Evidence | ConvertFrom-Json
$csvSource=$evidence.datasets.Payment
$parquetSource=$evidence.failure.after
$edgeSource=$evidence.datasets.CsvEdges
$tag='p4_physical_'+[guid]::NewGuid().ToString('N').Substring(0,16)

function Trino-P4([string] $Statement,[string] $User='p1-qualification') {
    $Statement | & $Docker exec -i $TrinoContainer trino --user $User --file /dev/stdin
    if ($LASTEXITCODE -ne 0) { throw 'Trino rejected a qualification statement' }
}
function Original-Location($Dataset,[string] $Format) {
    if ($Dataset.format -ne $Format -or $Dataset.data_uri -notmatch '^s3://[a-z0-9.-]+/ingestion/[a-z0-9_-]+/[a-f0-9-]{36}/data/$') {
        throw 'Dataset origin differs from the expected P4 export'
    }
    $Dataset.data_uri.Replace('s3://','s3a://')
}
foreach ($dataset in $csvSource,$parquetSource,$edgeSource) {
    if ($dataset.table -notmatch '^ds_[a-f0-9]{32}$') { throw 'Invalid P4 table identifier' }
    Trino-P4 "SHOW CREATE TABLE lake.finedata.$($dataset.table);" 'finedata-publisher'
}
$csv="lake.p1.$($tag)_csv"
$parquet="lake.p1.$($tag)_parquet"
$csvUri=Original-Location $csvSource 'CSV'
$parquetUri=Original-Location $parquetSource 'PARQUET'
$edgeUri=Original-Location $edgeSource 'CSV'

Trino-P4 "CREATE TABLE $csv (payment_id varchar, invoice_id varchar, payment_date varchar, amount varchar, payment_method varchar) WITH (format='CSV',skip_header_line_count=1,external_location='$csvUri');"
Trino-P4 "CREATE TABLE $parquet (payment_id bigint, invoice_id bigint, payment_date date, amount decimal(18,2), payment_method varchar) WITH (format='PARQUET',external_location='$parquetUri');"
Trino-P4 "SHOW CREATE TABLE $csv; SHOW CREATE TABLE $parquet;"
$pathColumn='"'+[char]36+'path"'
Trino-P4 "SELECT $pathColumn FROM $csv GROUP BY $pathColumn;"
Trino-P4 "SELECT $pathColumn FROM $parquet GROUP BY $pathColumn;"
$typed="SELECT CAST(payment_id AS bigint) AS payment_id, CAST(invoice_id AS bigint), CAST(payment_date AS date), CAST(amount AS decimal(18,2)) AS amount, payment_method FROM $csv"
$native="SELECT payment_id, invoice_id, payment_date, amount, payment_method FROM $parquet"
$result=@(Trino-P4 @"
WITH a AS ($typed),
b AS ($native),
only_a AS (SELECT * FROM a EXCEPT ALL SELECT * FROM b),
only_b AS (SELECT * FROM b EXCEPT ALL SELECT * FROM a)
SELECT (SELECT count(*) FROM a), (SELECT count(*) FROM b),
       (SELECT sum(amount) FROM a), (SELECT sum(amount) FROM b),
       (SELECT count(*) FROM only_a), (SELECT count(*) FROM only_b);
"@)
$result
$expected=[string]$csvSource.rows
if (($result -join [char]10) -notmatch ('^"'+$expected+'","'+$expected+'","([^"]+)","\1","0","0"$')) {
    throw 'Direct Payment comparison did not preserve the typed row multiset'
}

foreach ($mode in 'default','neutral') {
    $table="lake.p1.$($tag)_edge_$mode"
    $escape=if ($mode -eq 'neutral') {",csv_escape=U&'\001F'"} else {''}
    Trino-P4 "CREATE TABLE $table (row_id varchar,payload varchar,amount varchar) WITH (format='CSV',skip_header_line_count=1,external_location='$edgeUri'$escape);"
    Trino-P4 "SHOW CREATE TABLE $table;"
    Trino-P4 "SELECT row_id, payload IS NULL, length(payload), to_hex(to_utf8(payload)), amount FROM $table ORDER BY row_id;"
}
