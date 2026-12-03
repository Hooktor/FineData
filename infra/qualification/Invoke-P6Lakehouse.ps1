param(
    [string]$Docker='docker',
    [string]$EnvFile='local-data/p3.env',
    [string]$SecretDir='local-data/secrets',
    [string]$BaseUrl='http://127.0.0.1:4200',
    [string]$EvidenceDir='local-data/p6',
    [switch]$VerifyExistingBenchmarks
)
$ErrorActionPreference='Stop'
$api="$BaseUrl/api/v1"
$out=[IO.Directory]::CreateDirectory([IO.Path]::GetFullPath($EvidenceDir)).FullName
$compose=@('compose','--env-file',$EnvFile,'-f','compose.yaml','-f','compose.p6.yaml','--profile','demo','--profile','analytics')
$run=[guid]::NewGuid().ToString('N').Substring(0,10)

function Assert-P6($Condition,[string]$Message) { if (!$Condition) { throw $Message } }
function Read-P6([string]$Route) { Invoke-RestMethod "$api/$Route" }
function Post-P6([string]$Route,$Body,[string]$Key='') {
    $headers=@{}
    if ($Key) { $headers['Idempotency-Key']=$Key }
    $bytes=[Text.Encoding]::UTF8.GetBytes((ConvertTo-Json -InputObject $Body -Depth 15 -Compress))
    Invoke-RestMethod "$api/$Route" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $bytes
}
function Wait-P6([string]$Route,[string]$Field,[string]$Expected) {
    $until=[DateTime]::UtcNow.AddSeconds(150)
    do {
        $state=Read-P6 $Route
        if ($state.$Field -eq $Expected) { return $state }
        if ($state.$Field -in @('FAILED','UNCERTAIN')) { throw "$Route returned $($state.$Field). $($state.error)" }
        Start-Sleep -Milliseconds 550
    } while ([DateTime]::UtcNow -lt $until)
    throw "Timed out: $Route"
}
function Operation-P6($Operation) {
    "Waiting for $($Operation.kind) $($Operation.id)" | Out-Host
    Wait-P6 "iceberg/operations/$($Operation.id)" state COMPLETED
}
function Query-P6([string]$Sql) {
    $item=Post-P6 'queries' @{sql=$Sql;max_rows=500;timeout_seconds=25}
    $null=Wait-P6 "queries/$($item.id)" state COMPLETED
    Read-P6 "queries/$($item.id)/results"
}
function Query-SnapshotP6([string]$Sql) {
    $result=@($Sql | & $Docker @compose exec -T trino trino --user finedata-explorer --output-format TSV)
    Assert-P6 ($LASTEXITCODE -eq 0 -and $result.Count -eq 1) 'Native Trino snapshot query failed.'
    $result[0] -split "\t"
}
function Stage-P6($Source,$Table,[string]$Destination,[switch]$Protect) {
    $fields=Read-P6 "sources/$($Source.id)/tables/$($Table.id)/columns"
    $columns=@($fields | ForEach-Object {
        $policy=if ($Protect -and $_.name -eq 'last_name') {'FULL_MASK'} elseif ($Protect -and $_.name -eq 'email') {'HASH'} else {'NONE'}
        @{name=$_.name;policy=$policy}
    })
    @{source_id=$Source.id;table_id=$Table.id;columns=$columns;destination=$Destination;format='PARQUET'
        compression='SNAPPY';partition_by=@();batch_size=17;fetch_size=13}
}

& $Docker @compose run --rm --no-deps -e FINEDATA_DEMO_DATABASE=FineDataIcebergDemo demo-seed |
    Tee-Object -FilePath (Join-Path $out 'fixture.txt') | Out-Host
Assert-P6 ($LASTEXITCODE -eq 0) 'Dedicated Iceberg fixture failed.'
$inputReader='export SQLCMDPASSWORD="$(cat /run/secrets/demo-sqlserver-reader)"; /opt/mssql-tools18/bin/sqlcmd -S demo-sqlserver -U finedata_reader -d FineDataIcebergDemo -C -b -h -1 -W -s "|" -Q "SET NOCOUNT ON; SELECT COUNT_BIG(*), SUM(amount) FROM dbo.InvoiceInitial; SELECT COUNT_BIG(*), SUM(amount) FROM dbo.Invoice;"; #'
$baseline=@($inputReader | & $Docker @compose run --rm --no-deps -T --entrypoint /bin/bash demo-seed -s)
Assert-P6 ($LASTEXITCODE -eq 0) 'Independent source aggregates failed.'
$values=@($baseline | Where-Object { $_ -match '^\d+\|' })
Assert-P6 ($values.Count -eq 2) 'SQL Server did not return both reference aggregates.'
$values | Set-Content -LiteralPath (Join-Path $out 'invoice-source.txt') -Encoding UTF8
$source=(Read-P6 'sources?size=100').items | Where-Object database -eq FineDataIcebergDemo | Select-Object -First 1
if (!$source) {
    $configuration=@{engine='sqlserver';name='Qualification Iceberg';host='demo-sqlserver';port=1433
        database='FineDataIcebergDemo';username='finedata_reader';tls_enabled=$true;trust_server_certificate=$true
        timeout_seconds=5;password=[IO.File]::ReadAllText((Join-Path $SecretDir 'demo-sqlserver-reader')).Trim()}
    try {
        $test=Post-P6 'connection-tests' $configuration
        $null=Wait-P6 "connection-tests/$($test.id)" status SUCCEEDED
        $source=Post-P6 'sources' @{configuration=$configuration;test_id=$test.id}
    } finally { $configuration.Remove('password') }
}
$tables=(Read-P6 "sources/$($source.id)/tables?schema=dbo").items
$evidence=[ordered]@{}
foreach($kind in @('Invoice','Customer')) {
    $initial=$tables | Where-Object name -eq ($kind+'Initial') | Select-Object -First 1
    $extra=$tables | Where-Object name -eq ($kind+'Append') | Select-Object -First 1
    Assert-P6 ($initial -and $extra) "$kind qualification views were not listed."
    $isCustomer=$kind -eq 'Customer'
    $label=$kind.ToLowerInvariant()
    $body=@{name="Iceberg $kind $run";ingestion=(Stage-P6 $source $initial "p6-$label-first-$run" -Protect:$isCustomer)}
    if (!$isCustomer) { $body.partition=@{transform='MONTH';column='invoice_date'} }
    $create=Operation-P6 (Post-P6 'iceberg/tables' $body "p6-$label-create-$run")
    $id=$create.table_id
    $route="iceberg/tables/$id"
    $before=Read-P6 $route
    Assert-P6 ($before.snapshot.snapshot_id -eq $create.snapshot_id) 'Snapshot and operation do not agree.'
    $stage=Post-P6 'storage/jobs' (Stage-P6 $source $extra "p6-$label-append-$run" -Protect:$isCustomer) "p6-$label-stage-$run"
    $add=@{job_id=$stage.id}
    $appendKey="p6-$label-append-$run"
    $append=Operation-P6 (Post-P6 "$route/append" $add $appendKey)
    $retry=Post-P6 "$route/append" $add $appendKey
    Assert-P6 ($retry.id -eq $append.id -and $retry.snapshot_id -eq $append.snapshot_id) 'Identical retry changed the operation.'
    try {
        $null=Post-P6 "$route/append" $add "$appendKey-different"
        throw 'Same staging job was accepted with another key.'
    } catch {
        if (!$_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 409) { throw }
    }
    $after=Read-P6 $route
    $history=Read-P6 "$route/snapshots"
    Assert-P6 ($history.Count -eq 2 -and $history[0].parent_id -eq $create.snapshot_id) 'Unexpected snapshot lineage.'
    $old=Read-P6 "$route/preview?snapshot=$($create.snapshot_id)"
    Assert-P6 ($old.historical -and $old.snapshot_id -eq $create.snapshot_id -and $old.rows.Count -gt 0) 'Historical preview failed.'
    $when=[uri]::EscapeDataString(([DateTimeOffset]$history[0].committed_at).ToString('o'))
    $byDate=Read-P6 "$route/preview?at=$when"
    Assert-P6 ($byDate.snapshot_id -eq $append.snapshot_id) 'Time travel by timestamp failed.'
    $compare=Read-P6 "$route/compare?from=$($create.snapshot_id)&to=$($append.snapshot_id)"
    $expected=if ($isCustomer) {60} else {180}
    Assert-P6 ($compare.from_rows -eq $expected -and $compare.to_rows -eq 2*$expected -and $compare.delta -eq $expected) 'Unexpected row delta.'
    $tableName="iceberg.finedata_iceberg.$($after.table.table)"
    if ($isCustomer) {
        $filter=" WHERE last_name IS DISTINCT FROM '****' OR email IS NULL OR NOT regexp_like(email, '^[a-f0-9]{64}$')"
        $live=Query-P6 "SELECT count(*) FROM $tableName$filter"
        $historic=Query-SnapshotP6 "SELECT count(*) FROM $tableName FOR VERSION AS OF $($create.snapshot_id)$filter;"
        Assert-P6 ($live.rows[0][0] -eq '0' -and $historic[0] -eq '0') 'Cleartext or masking violation in Iceberg data.'
    } else {
        $first=Query-SnapshotP6 "SELECT count(*),sum(amount) FROM $tableName FOR VERSION AS OF $($create.snapshot_id);"
        $full=Query-P6 "SELECT count(*),sum(amount) FROM $tableName"
        Assert-P6 (($first -join '|') -eq $values[0] -and ($full.rows[0] -join '|') -eq $values[1]) 'SQL Server and Iceberg counts or DECIMAL sums differ.'
    }
    $column=Operation-P6 (Post-P6 "$route/columns" @{name='qualification_note';type='VARCHAR'} "p6-$label-column-$run")
    $evolved=Read-P6 $route
    Assert-P6 ($evolved.fields.name -contains 'qualification_note' -and $evolved.rows -eq $after.rows -and $column.snapshot_id -eq $append.snapshot_id) 'Schema evolution changed the rows or snapshot.'
    $nulls=Query-P6 "SELECT count(*) FROM $tableName WHERE qualification_note IS NOT NULL"
    Assert-P6 ($nulls.rows[0][0] -eq '0') 'Existing rows have a value in the new nullable column.'
    $evidence[$kind]=@{create=$create;append=$append;schema=$column;table=$evolved;snapshots=$history;comparison=$compare;files=(Read-P6 "$route/files")}
    "Verified $kind $id, $($before.rows) to $($after.rows) rows, snapshots $($create.snapshot_id) and $($append.snapshot_id)"
}
if ($VerifyExistingBenchmarks) {
    foreach($id in @('10704acc-1622-49ed-ae90-00049888ce50','68c9453b-a4bb-4c4e-bb2e-3852ab3faa08')) {
        $campaign=Read-P6 "benchmarks/$id"
        Assert-P6 ($campaign.state -eq 'COMPLETED') 'A demonstration campaign is unavailable.'
    }
}
[IO.File]::WriteAllText((Join-Path $out 'latest.json'),(ConvertTo-Json $evidence -Depth 20),[Text.UTF8Encoding]::new($false))
'P6 fixtures verified.'
