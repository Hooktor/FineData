param([string] $Docker='docker', [string] $ApiContainer='finedata-p1-qualified-app-api-1',
      [string] $BaseUrl='http://127.0.0.1:4200', [string] $P4Evidence='local-data/p4-qualification/evidence.json',
      [string] $Output='local-data/p4-qualification/csv-derivation-samples.csv',
      [ValidateRange(3,20)][int] $Repeats=3)
$ErrorActionPreference='Stop'
$api="$BaseUrl/api/v1"
$evidence=Get-Content -Encoding utf8 -Raw -LiteralPath $P4Evidence | ConvertFrom-Json
$payment=$evidence.datasets.Payment
$template=(Invoke-RestMethod "$api/storage/jobs/$($payment.id)").request
if ($template.format -ne 'CSV' -or $template.compression -ne 'GZIP') { throw 'Expected the Payment CSV GZIP source configuration' }
$reference=(Invoke-RestMethod "$api/storage/jobs/$($payment.id)/result").files.sha256 | Sort-Object
$tag=[guid]::NewGuid().ToString('N').Substring(0,12)
$since=[DateTime]::UtcNow.ToString('o')
$samples=foreach ($iteration in 0..$Repeats) {
    $template.destination="measure-p4-csv-$tag-$iteration"
    $body=ConvertTo-Json -InputObject $template -Depth 10 -Compress
    $job=Invoke-RestMethod -Method Post -Uri "$api/storage/jobs" -Body $body -ContentType 'application/json'
    $deadline=[DateTime]::UtcNow.AddMinutes(3)
    $dataset=$null
    do {
        try { $dataset=Invoke-RestMethod "$api/storage/datasets/$($job.id)" }
        catch { if (!$_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 404) { throw } }
        if ($dataset -and $dataset.state -in 'PUBLISHED','FAILED') { break }
        $state=Invoke-RestMethod "$api/storage/jobs/$($job.id)"
        if ($state.status -eq 'FAILED') { throw 'Ingestion failed before publication' }
        Start-Sleep -Milliseconds 400
    } while ([DateTime]::UtcNow -lt $deadline)
    if ($dataset.state -ne 'PUBLISHED' -or $dataset.rows -ne $payment.rows) { throw 'Payment publication failed or its row count changed' }
    $hashes=(Invoke-RestMethod "$api/storage/jobs/$($job.id)/result").files.sha256 | Sort-Object
    if (($reference -join ',') -cne ($hashes -join ',')) { throw 'Original CSV bytes differ from the qualification snapshot' }
    $pattern='input_bytes=(\d+) derived_verified_bytes=(\d+) conversion_us=(\d+) derivation_us=(\d+) publication_us=(\d+)'
    $logDeadline=[DateTime]::UtcNow.AddSeconds(5)
    do {
        $line=(& $Docker logs --since $since $ApiContainer 2>&1 | Select-String -SimpleMatch ("csv_derivation dataset="+$job.id) | Select-Object -Last 1).Line
        if ($line) { break }
        Start-Sleep -Milliseconds 150
    } while ([DateTime]::UtcNow -lt $logDeadline)
    if ($line -notmatch $pattern) { throw 'Missing or invalid publication metrics' }
    if ([long]$Matches[1] -ne $dataset.bytes) { throw 'Original file size differs from the ingestion manifest' }
    [pscustomobject]@{
        iteration=$iteration
        kind=if ($iteration -eq 0) { 'warmup' } else { 'measured' }
        dataset=$job.id
        rows=$dataset.rows
        input_bytes=[long]$Matches[1]
        derived_verified_bytes=[long]$Matches[2]
        conversion_us=[long]$Matches[3]
        derivation_us=[long]$Matches[4]
        publication_us=[long]$Matches[5]
    }
}
[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName([IO.Path]::GetFullPath($Output))) | Out-Null
$samples | Export-Csv -NoTypeInformation -Encoding utf8 -LiteralPath $Output
$samples | Format-Table
