[CmdletBinding()]
param(
    [ValidateSet('Small','Medium','Large')] [string] $Profile='Small',
    [string] $BaseUrl='http://127.0.0.1:4200',
    [string] $Docker='docker',
    [string] $EnvFile='local-data/p3.env',
    [string] $SecretDir='local-data/secrets',
    [string] $EvidenceDir='local-data/p5',
    [string] $CampaignId,
    [switch] $Compact,
    [switch] $LaunchOnly
)
$ErrorActionPreference='Stop'
$api="$BaseUrl/api/v1"
$evidence=[IO.Directory]::CreateDirectory([IO.Path]::GetFullPath($EvidenceDir)).FullName
$compose=@('compose','--env-file',$EnvFile,'--profile','demo','--profile','analytics')

function Assert-P5($Condition, [string] $Message) {
    if (!$Condition) { throw $Message }
}
function Get-P5([string] $Path) {
    $response=Invoke-WebRequest -UseBasicParsing -Uri "$api/$Path"
    ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()))
}
function Post-P5([string] $Path, $Body) {
    $data=if ($null -eq $Body) { 'null' } else { ConvertTo-Json -InputObject $Body -Depth 16 -Compress }
    try {
        $response=Invoke-WebRequest -UseBasicParsing -Uri "$api/$Path" -Method Post -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($data))
    } catch {
        if ($Path -like 'benchmarks*' -and $_.ErrorDetails.Message) { throw "$Path : $($_.ErrorDetails.Message)" }
        throw "POST $Path failed: $($_.Exception.Message)"
    }
    ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()))
}
if (!$CampaignId) {
    $database='FineDataBench'+$Profile
    & $Docker @compose run --rm --no-deps -e "FINEDATA_DEMO_DATABASE=$database" demo-seed
    Assert-P5 ($LASTEXITCODE -eq 0) 'SQL Server seed failed.'
    $source=(Get-P5 'sources?size=100').items | Where-Object database -eq $database | Select-Object -First 1
    if (!$source) {
        $configuration=@{
            engine='sqlserver'; name="Benchmark $Profile"; host='demo-sqlserver'; port=1433
            database=$database; username='finedata_reader'; tls_enabled=$true; trust_server_certificate=$true
            timeout_seconds=5; password=[IO.File]::ReadAllText((Join-Path $SecretDir 'demo-sqlserver-reader')).Trim()
        }
        try {
            $test=Post-P5 'connection-tests' $configuration
            $deadline=[DateTime]::UtcNow.AddSeconds(25)
            do {
                Start-Sleep -Milliseconds 350
                $test=Get-P5 "connection-tests/$($test.id)"
            } while ($test.status -in @('QUEUED','RUNNING') -and [DateTime]::UtcNow -lt $deadline)
            Assert-P5 ($test.status -eq 'SUCCEEDED') 'The benchmark source did not pass a real connection diagnostic.'
            $source=Post-P5 'sources' @{configuration=$configuration;test_id=$test.id}
        } finally { $configuration.Remove('password') }
    }
    $table=(Get-P5 "sources/$($source.id)/tables?schema=dbo").items | Where-Object name -eq 'Invoice' | Select-Object -First 1
    Assert-P5 $table 'Invoice table missing.'
    $columns=Get-P5 "sources/$($source.id)/tables/$($table.id)/columns"
    $scenarios=@(
        @{label='CSV brut';format='CSV';compression='UNCOMPRESSED';partition_by=@();batch_size=1000},
        @{label='CSV GZIP';format='CSV';compression='GZIP';partition_by=@();batch_size=1000},
        @{label='Parquet brut';format='PARQUET';compression='UNCOMPRESSED';partition_by=@();batch_size=1000},
        @{label='Parquet Snappy';format='PARQUET';compression='SNAPPY';partition_by=@();batch_size=1000},
        @{label='Parquet ZSTD';format='PARQUET';compression='ZSTD';partition_by=@();batch_size=1000},
        @{label='Parquet Snappy partitionné';format='PARQUET';compression='SNAPPY';partition_by=@('invoice_date');batch_size=1000},
        @{label='Parquet Snappy batch 5 000';format='PARQUET';compression='SNAPPY';partition_by=@();batch_size=5000}
    )
    if ($Compact) { $scenarios=@($scenarios[0],$scenarios[2],$scenarios[3],$scenarios[5],$scenarios[6]) }
    $request=@{
        name="$Profile Invoice · $([DateTime]::Now.ToString('yyyy-MM-dd HH:mm'))"
        source_id=$source.id; table_id=$table.id; fetch_size=1000
        columns=@($columns | ForEach-Object {
            @{name=$_.name;policy=if ($_.name -eq 'customer_id') {'HASH'} else {'NONE'}}
        })
        scenarios=$scenarios; warmup=1; repetitions=3
        queries=@('COUNT','SUM','STATUS','PERIOD','PARTITION_FILTER','PROJECTION')
        amount_column='amount'; status_column='status'; date_column='invoice_date'
        period_start='2026-10-01'; period_end='2026-11-01'
        projection=@('invoice_id','amount','customer_id')
    }
    [IO.File]::WriteAllText((Join-Path $evidence 'last-request.json'), (ConvertTo-Json $request -Depth 16), [Text.UTF8Encoding]::new($false))
    $campaign=Post-P5 'benchmarks' $request
    Assert-P5 ($campaign.state -eq 'DRAFT') 'Campaign creation did not return a draft.'
    $CampaignId=$campaign.id
    $campaign=Post-P5 "benchmarks/$CampaignId/launch" $null
    Assert-P5 ($campaign.state -in @('PENDING','RUNNING')) 'Campaign was not queued.'
    [IO.File]::WriteAllText((Join-Path $evidence 'last-campaign.txt'), $CampaignId)
    Write-Output "Campaign $CampaignId ($Profile) $($campaign.state)"
    if ($LaunchOnly) { return }
}
if ((Get-P5 "benchmarks/$CampaignId").state -eq 'DRAFT') {
    $campaign=Post-P5 "benchmarks/$CampaignId/launch" $null
    [IO.File]::WriteAllText((Join-Path $evidence 'last-campaign.txt'), $CampaignId)
    Write-Output "Campaign $CampaignId ($Profile) $($campaign.state)"
    if ($LaunchOnly) { return }
}
$containers=@(& $Docker @compose ps --status running --format '{{.Name}}')
Assert-P5 ($LASTEXITCODE -eq 0 -and $containers.Count -gt 0) 'No running Docker containers could be measured.'
$previous=-1
for ($sample=0; $sample -lt 960; $sample++) {
    $campaign=Get-P5 "benchmarks/$CampaignId"
    if ($campaign.completed_runs -ne $previous) {
        $previous=$campaign.completed_runs
        Write-Output "$($campaign.state) $previous/$($campaign.expected_runs)"
    }
    if ($campaign.state -in @('COMPLETED','FAILED')) { break }
    $stamp=[DateTime]::UtcNow.ToString('o')
    $stats=@(& $Docker stats --no-stream --format '{{.Name}}|{{.MemUsage}}|{{.CPUPerc}}' @containers)
    Assert-P5 ($LASTEXITCODE -eq 0) 'Docker stats failed.'
    foreach ($line in $stats) { "$stamp|$line" | Add-Content -LiteralPath (Join-Path $evidence "$CampaignId-memory.txt") -Encoding UTF8 }
    Start-Sleep -Seconds 5
}
$export=Invoke-WebRequest -UseBasicParsing -Uri "$api/benchmarks/$CampaignId/export?format=json"
$csv=Invoke-WebRequest -UseBasicParsing -Uri "$api/benchmarks/$CampaignId/export?format=csv"
[IO.File]::WriteAllBytes((Join-Path $evidence "$CampaignId.json"), $export.RawContentStream.ToArray())
[IO.File]::WriteAllBytes((Join-Path $evidence "$CampaignId.csv"), $csv.RawContentStream.ToArray())
$inspection=@(& $Docker inspect --format '{{.Name}}|{{.State.OOMKilled}}|{{.RestartCount}}' @containers)
Assert-P5 ($LASTEXITCODE -eq 0) 'Docker state inspection failed.'
$inspection | Set-Content -LiteralPath (Join-Path $evidence "$CampaignId-containers.txt") -Encoding UTF8
Assert-P5 (!($inspection -match '\|true\|')) 'An observed container was OOM killed.'
Assert-P5 ($campaign.state -eq 'COMPLETED') "Campaign $CampaignId $($campaign.state): $($campaign.error)"
Assert-P5 ($campaign.completed_runs -eq $campaign.expected_runs) 'Campaign is missing runs.'
$exported=ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($export.RawContentStream.ToArray()))
$expectedRows=@{Small=10002;Medium=100002;Large=1000002}[$Profile]
Assert-P5 (@($exported.runs | Where-Object { $_.result.integrity.rows -ne $expectedRows }).Count -eq 0) 'A run has an unexpected source row count.'
Assert-P5 (@($exported.runs | Where-Object { !$_.result.integrity.schema_verified -or $_.result.integrity.mask_violations -ne 0 }).Count -eq 0) 'An integrity check is missing or failed.'
Assert-P5 (@($exported.comparison.pairs | Where-Object { $_.factor -eq 'FORMAT' -and !$_.sql_comparable }).Count -gt 0) 'CSV SQL was not reported with distinct semantics.'
Assert-P5 ($csv.Content -match 'storage.original_bytes') 'CSV export lacks storage metrics.'
Write-Output "Qualified campaign $CampaignId. CSV and JSON saved under $evidence."
