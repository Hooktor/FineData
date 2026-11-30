param([string] $BaseUrl='http://127.0.0.1:4200', [string] $EvidenceDir='local-data/p4-qualification',
      [string] $Docker='docker', [switch] $PublicationFailure, [switch] $CsvEdges)
$ErrorActionPreference='Stop'
$api="$BaseUrl/api/v1"
$out=[IO.Directory]::CreateDirectory([IO.Path]::GetFullPath($EvidenceDir)).FullName

function Assert-P4($Condition,[string] $Message) { if (!$Condition) {throw $Message} }

function Post-P4([string] $Path,$Body) {
    $response=Invoke-WebRequest -UseBasicParsing -Uri "$api/$Path" -Method Post -ContentType 'application/json; charset=utf-8' -Body (ConvertTo-Json -InputObject $Body -Depth 12 -Compress)
    ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()))
}

function Get-P4([string] $Path) {
    $response=Invoke-WebRequest -UseBasicParsing -Uri "$api/$Path"
    ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()))
}

function Await-P4([string] $Path,[string] $Field,[string[]] $Terminals,[string] $Expected) {
    $deadline=[DateTime]::UtcNow.AddSeconds(150)
    do {
        try {
            $r=Get-P4 $Path
            if ($r.$Field -in $Terminals) {
                Assert-P4 ($r.$Field -eq $Expected) "$Path returned $($r.$Field) instead of $Expected. $($r.error)"
                return $r
            }
        } catch {
            if (!$_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 404) {throw}
        }
        Start-Sleep -Milliseconds 450
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "No terminal status for $Path"
}

$run=[DateTime]::UtcNow.ToString('HHmmssfff')
$source=(Invoke-RestMethod "$api/sources?size=100").items | Where-Object {
    $_.host -eq 'demo-sqlserver' -and $_.database -eq 'FineDataDemo'
} | Select-Object -First 1
Assert-P4 $source 'Configure a read-only FineDataDemo source first.'
$tables=(Invoke-RestMethod "$api/sources/$($source.id)/tables?schema=dbo").items

function Start-P4([string] $Table,[string] $Format,[string] $Compression,[string[]] $Partitions=@()) {
    $tableInfo=$tables | Where-Object name -eq $Table
    Assert-P4 $tableInfo "Missing source table $Table"
    $columns=Invoke-RestMethod "$api/sources/$($source.id)/tables/$($tableInfo.id)/columns"
    $job=Post-P4 'storage/jobs' @{
        source_id=$source.id; table_id=$tableInfo.id; destination=('p4-'+$Table.ToLowerInvariant()+'-'+$run)
        columns=@($columns | ForEach-Object {
            @{name=$_.name;policy=if ($Table -eq 'Customer' -and $_.name -eq 'last_name') {'FULL_MASK'}
                elseif ($Table -eq 'Customer' -and $_.name -eq 'email') {'HASH'} else {'NONE'}}
        })
        format=$Format; compression=$Compression; partition_by=@($Partitions); batch_size=23; fetch_size=17
    }
    $job.id
}

function Sql-P4([string] $Sql, [int] $Rows=100, [int] $Timeout=15, [string] $Expected='COMPLETED') {
    $item=Post-P4 'queries' @{sql=$Sql;max_rows=$Rows;timeout_seconds=$Timeout}
    $query=Await-P4 "queries/$($item.id)" state @('COMPLETED','FAILED') $Expected
    $result=$null
    if ($Expected -eq 'COMPLETED') { $result=Get-P4 "queries/$($query.id)/results" }
    @{query=$query;result=$result}
}

$jobs=[ordered]@{
    Customer=(Start-P4 Customer PARQUET SNAPPY)
    Invoice=(Start-P4 Invoice PARQUET ZSTD @('invoice_date'))
    Payment=(Start-P4 Payment CSV GZIP)
}
if ($CsvEdges) { $jobs.CsvEdges=Start-P4 P4CsvFixture CSV UNCOMPRESSED }
$datasets=[ordered]@{}
foreach ($name in $jobs.Keys) {
    $id=$jobs[$name]
    $null=Await-P4 "storage/jobs/$id" status @('COMPLETED','FAILED') COMPLETED
    $datasets[$name]=Await-P4 "storage/datasets/$id" state @('PUBLISHED','FAILED') PUBLISHED
    $files=Invoke-RestMethod "$api/storage/datasets/$id/files?size=100"
    Assert-P4 (@($files).Count -eq $datasets[$name].files) "$($name): file inventory count mismatch"
    Assert-P4 (@($files | Where-Object { !$_.last_modified -or !$_.sha256 }).Count -eq 0) "Missing S3 verification metadata"
    Write-Output "$name published: $($datasets[$name].table)"
}
$protected=Sql-P4 "SELECT last_name,email FROM lake.finedata.$($datasets.Customer.table) ORDER BY customer_id" 500
foreach ($row in $protected.result.rows) {
    Assert-P4 (($row[0] -ceq '****') -and ($row[1] -cmatch '^[a-f0-9]{64}$')) 'Protected SQL fields differ from policy'
}
Assert-P4 ($protected.query.row_count -eq $datasets.Customer.rows) 'Customer SQL row count differs from ingestion'
$invoice=Sql-P4 "SELECT count(*) AS rows,count(DISTINCT invoice_date) AS partitions,sum(amount) AS total FROM lake.finedata.$($datasets.Invoice.table)"
$payment=Sql-P4 "SELECT count(*) AS rows,sum(amount) AS total FROM lake.finedata.$($datasets.Payment.table)"
$invoiceRow=$invoice.result.rows[0]
$paymentRow=$payment.result.rows[0]
Write-Output ("Invoice SQL: "+($invoiceRow -join '|'))
Write-Output ("Payment SQL: "+($paymentRow -join '|'))
Assert-P4 ($invoiceRow[0] -eq $datasets.Invoice.rows -and $invoiceRow[1] -eq $datasets.Invoice.partitions) 'Invoice mismatch'
Assert-P4 ($paymentRow[0] -eq $datasets.Payment.rows) 'Payment mismatch'
$partitionList=Invoke-RestMethod "$api/storage/datasets/$($datasets.Invoice.id)/partitions"
Assert-P4 (@($partitionList).Count -eq $datasets.Invoice.partitions) 'Partitions API differs from catalog'
$limited=Sql-P4 "SELECT customer_id FROM lake.finedata.$($datasets.Customer.table)" 5
Assert-P4 ($limited.query.row_count -eq 5 -and $limited.result.truncated) 'Result bound did not truncate'
try {
    $null=Post-P4 'queries' @{sql="/* P4 negative check */ DELETE FROM lake.finedata.$($datasets.Customer.table)"}
    throw 'Write was accepted'
} catch {
    Assert-P4 ($_.Exception.Response -and [int]$_.Exception.Response.StatusCode -eq 422) 'Expected HTTP 422 for write'
}
$forbidden=Sql-P4 'SELECT node_id FROM system.runtime.nodes' 1 15 FAILED
$timeout=Sql-P4 'SELECT count(*) FROM UNNEST(sequence(1,10000)) a(x) CROSS JOIN UNNEST(sequence(1,10000)) b(y) WHERE mod(x*y + x + y, 37) = 1' 1 1 FAILED
Assert-P4 ($timeout.query.error -match 'D.lai') ('Timeout error not confirmed: '+$timeout.query.error)
$replay=Post-P4 "storage/datasets/$($datasets.Invoice.id)/publication" $null
Assert-P4 ($replay.state -eq 'PUBLISHED' -and $replay.table -eq $datasets.Invoice.table -and $replay.published_at -eq $datasets.Invoice.published_at) 'Publication replay changed dataset identity'

$csvProof=$null
if ($CsvEdges) {
    $csvProof=Sql-P4 "SELECT payload,amount FROM lake.finedata.$($datasets.CsvEdges.table) ORDER BY row_id"
    $rows=$csvProof.result.rows
    Assert-P4 ($rows.Count -eq 4) 'CSV edge row count mismatch'
    $multiLine=([string][char]233)+',"quote"'+[char]13+[char]10+'line'
    Assert-P4 ($null -eq $rows[0][0] -and $rows[1][0] -ceq '' -and $rows[2][0] -ceq $multiLine -and $rows[3][0] -ceq '\N') 'CSV text/NULL semantics changed'
    Assert-P4 ($rows[2][1] -ceq '99999999999999.99') 'CSV decimal precision changed'
    Write-Output 'CSV edges confirmed in Trino: NULL, empty, Unicode, quotation, comma, CRLF and literal null marker.'
}

$failure=$null
if ($PublicationFailure) {
    & $Docker compose --env-file local-data/p3.env --profile analytics stop trino
    if ($LASTEXITCODE) {throw 'Could not suspend Trino for the failure scenario'}
    try {
        $retryId=Start-P4 Payment PARQUET SNAPPY
        $ingested=Await-P4 "storage/jobs/$retryId" status @('COMPLETED','FAILED') COMPLETED
        $failed=Await-P4 "storage/datasets/$retryId" state @('PUBLISHED','FAILED') FAILED
    } finally {
        & $Docker compose --env-file local-data/p3.env --profile analytics up -d --wait --wait-timeout 180 trino
        if ($LASTEXITCODE) {throw 'Trino could not be restored'}
    }
    $null=Post-P4 "storage/datasets/$retryId/publication" $null
    $retry=Await-P4 "storage/datasets/$retryId" state @('PUBLISHED','FAILED') PUBLISHED
    $after=Invoke-RestMethod "$api/storage/jobs/$retryId"
    Assert-P4 ($after.finished_at -eq $ingested.finished_at -and $retry.id -eq $failed.id) 'Retry executed a new ingestion'
    $failure=@{before=$failed; after=$retry}
    Write-Output 'Controlled failure and retry confirmed with unchanged ingestion job.'
}
$report=@{datasets=$datasets;invoice=$invoice;payment=$payment;limit=$limited;forbidden=$forbidden;timeout=$timeout;failure=$failure;csv_edges=$csvProof}
[IO.File]::WriteAllText((Join-Path $out 'evidence.json'),(ConvertTo-Json -InputObject $report -Depth 16))
Write-Output 'Read-only SQL, result limits, timeout and catalog boundaries confirmed.'
