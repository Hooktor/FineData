param([string] $BaseUrl = 'http://127.0.0.1:4200', [string] $EvidenceDir = 'local-data/p3-qualification')
$ErrorActionPreference = 'Stop'
$api = "$BaseUrl/api/v1"

function Assert-That($Condition, [string] $Message) {
    if (!$Condition) { throw $Message }
}

function Post-Json([string] $Path, $Body, [hashtable] $Headers = @{}) {
    $payload = ConvertTo-Json -InputObject $Body -Depth 12 -Compress
    $response = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$api/$Path" -ContentType 'application/json' -Body $payload -Headers $Headers
    [pscustomobject]@{ Status = [int] $response.StatusCode; Data = ConvertFrom-Json $response.Content }
}

function Expect-Status($Call, [int] $Status) {
    try { & $Call | Out-Null }
    catch {
        if ($_.Exception.Response -and [int] $_.Exception.Response.StatusCode -eq $Status) { return }
        throw
    }
    throw "Expected HTTP $Status"
}

$source = (Invoke-RestMethod "$api/sources?size=100").items | Where-Object {
    $_.host -eq 'demo-sqlserver' -and $_.database -eq 'FineDataDemo'
} | Select-Object -First 1
Assert-That $source 'Configure a read-only FineDataDemo source before running P3 qualification.'
$tables = (Invoke-RestMethod "$api/sources/$($source.id)/tables?schema=dbo").items
$runName = [DateTime]::UtcNow.ToString('HHmmssfff')

function New-Export([string] $Table, [string] $Name, [string] $Format, [string] $Compression,
                    [string[]] $Partitions = @(), [hashtable] $Protection = @{}) {
    $metadata = $tables | Where-Object name -eq $Table
    Assert-That $metadata "Demo table $Table is unavailable."
    $columns = Invoke-RestMethod "$api/sources/$($source.id)/tables/$($metadata.id)/columns"
    [ordered]@{
        source_id = $source.id
        table_id = $metadata.id
        destination = "$Name-$runName"
        format = $Format
        compression = $Compression
        batch_size = 23
        fetch_size = 17
        partition_by = @($Partitions)
        columns = @($columns | ForEach-Object {
            @{ name = $_.name; policy = if ($Protection.ContainsKey($_.name)) { $Protection[$_.name] } else { 'NONE' } }
        })
    }
}

function Start-Export($Request) {
    $headers = @{ 'Idempotency-Key' = [guid]::NewGuid().ToString() }
    $submission = Post-Json 'storage/jobs' $Request $headers
    Assert-That ($submission.Status -eq 202) 'Expected HTTP 202.'
    $id = $submission.Data.id
    $replayed = Post-Json 'storage/jobs' $Request $headers
    Assert-That ($id -eq $replayed.Data.id) 'Idempotency did not preserve the job ID.'
    $different = [ordered]@{}
    foreach ($key in $Request.Keys) { $different[$key] = $Request[$key] }
    $different.destination = 'mismatch'
    Expect-Status { Post-Json 'storage/jobs' $different $headers } 409
    $id
}

function Wait-Export($Id, [string] $Expected) {
    $deadline = [DateTime]::UtcNow.AddSeconds(120)
    do {
        $job = Invoke-RestMethod "$api/storage/jobs/$Id"
        if ($job.status -in 'COMPLETED','FAILED') {
            Assert-That ($job.status -eq $Expected) "Unexpected terminal status $($job.status): $($job.error)"
            return $job
        }
        Start-Sleep -Milliseconds 500
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timeout for $Id"
}

Assert-That ((Invoke-RestMethod "$BaseUrl/actuator/health").status -eq 'UP') 'Application health failed.'
$customer = New-Export 'Customer' 'customer-protected' 'PARQUET' 'SNAPPY' @() @{ last_name = 'FULL_MASK'; email = 'HASH' }
$protected = (Post-Json 'storage/preview' $customer).Data
$again = (Post-Json 'storage/preview' $customer).Data
Assert-That ($protected.rows.Count -gt 0) 'Protected preview is empty.'
$last = [Array]::IndexOf([array] $protected.columns, 'last_name')
$email = [Array]::IndexOf([array] $protected.columns, 'email')
Assert-That (($last -ge 0) -and ($email -ge 0)) 'Protected columns missing.'
foreach ($row in $protected.rows) {
    Assert-That (($row[$last] -eq '****') -and ($row[$email] -cmatch '^[a-f0-9]{64}$')) 'Protected preview contains an invalid value.'
}
Assert-That ((ConvertTo-Json -InputObject $protected -Depth 6) -ceq (ConvertTo-Json -InputObject $again -Depth 6)) 'Protected preview is not deterministic.'

$requests = [ordered]@{
    Customer = $customer
    InvoiceParquet = New-Export 'Invoice' 'invoice-partitioned' 'PARQUET' 'ZSTD' @('invoice_date')
    InvoiceCsv = New-Export 'Invoice' 'invoice-csv' 'CSV' 'UNCOMPRESSED'
    Payment = New-Export 'Payment' 'payment-gzip' 'CSV' 'GZIP'
    Failure = New-Export 'Invoice' 'invoice-rejected' 'PARQUET' 'UNCOMPRESSED' @('status')
}
$jobs = [ordered]@{}
foreach ($key in $requests.Keys) { $jobs[$key] = Start-Export $requests[$key] }
$directory = [IO.Directory]::CreateDirectory([IO.Path]::GetFullPath($EvidenceDir)).FullName
$reports = [ordered]@{}
foreach ($key in $jobs.Keys) {
    $id = $jobs[$key]
    $failed = $key -eq 'Failure'
    $job = Wait-Export $id $(if ($failed) { 'FAILED' } else { 'COMPLETED' })
    if ($failed) {
        Expect-Status { Invoke-RestMethod "$api/storage/jobs/$id/result" } 409
        $prefix = 'ingestion/{0}/{1}/' -f $job.request.destination, $job.id
        [IO.File]::WriteAllText((Join-Path $directory 'Failure.txt'), $prefix)
        $reports[$key] = [ordered]@{ job = $job; result = $null }
        continue
    }
    $result = Invoke-RestMethod "$api/storage/jobs/$id/result"
    Assert-That ($job.metrics.rows_read -gt 0) "$key returned no rows."
    Assert-That ($job.metrics.rows_read -eq $job.metrics.rows_written) "$key has a row count mismatch."
    Assert-That (@($result.checks | Where-Object status -ne 'PASS').Count -eq 0) "$key failed integrity checks."
    $reports[$key] = [ordered]@{ job = $job; result = $result }
    $inventory = @($result.files | ForEach-Object { "$($_.key)$([char]9)$($_.sha256)$([char]9)$($_.bytes)$([char]9)$($_.rows)" })
    [IO.File]::WriteAllLines((Join-Path $directory "$key.tsv"), [string[]] $inventory)
}
$filtered = Invoke-RestMethod "$api/storage/jobs?status=COMPLETED&source_id=$($source.id)&format=CSV&q=invoice-csv"
Assert-That ($filtered.items.id -contains $jobs.InvoiceCsv) 'List filters did not return the CSV job.'
[IO.File]::WriteAllText((Join-Path $directory 'rest-evidence.json'), (ConvertTo-Json -InputObject $reports -Depth 15))
foreach ($key in $reports.Keys) {
    $job = $reports[$key].job
    Write-Output "$key $($job.status): $($job.metrics.rows_written) rows, $($job.metrics.files) files, $($job.metrics.partitions) partitions, $($job.metrics.bytes) bytes, $($job.metrics.duration_ms) ms."
}
