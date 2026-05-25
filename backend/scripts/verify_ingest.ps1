$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$jarPath = Join-Path $root "target\campus-energy-dashboard-1.0.0.jar"

if (-not (Test-Path $jarPath)) {
    throw "Backend jar not found: $jarPath"
}

$psi = [System.Diagnostics.ProcessStartInfo]::new()
$psi.FileName = "java"
$psi.Arguments = "-jar `"$jarPath`" --server.port=8081"
$psi.WorkingDirectory = $root
$psi.UseShellExecute = $false
$psi.CreateNoWindow = $true

$process = [System.Diagnostics.Process]::Start($psi)

try {
    $health = $null
    for ($i = 0; $i -lt 25; $i++) {
        Start-Sleep -Seconds 1
        try {
            $health = Invoke-RestMethod -Uri "http://127.0.0.1:8081/api/ingest/health" -TimeoutSec 2
            break
        } catch {
            if ($process.HasExited) {
                throw "Backend exited before readiness with code $($process.ExitCode)."
            }
        }
    }

    if ($null -eq $health) {
        throw "Backend did not become ready on port 8081."
    }

    $mappingBody = @{
        sourceSystem = "verify-platform"
        mappings = @(
            @{
                externalDeviceId = "verify-meter-001"
                deviceId = "D01-DEV-001"
                enabled = $true
            }
        )
    } | ConvertTo-Json -Depth 8

    $mapping = Invoke-RestMethod `
        -Method Post `
        -Uri "http://127.0.0.1:8081/api/ingest/device-mappings" `
        -ContentType "application/json" `
        -Body $mappingBody `
        -TimeoutSec 10

    $eventId = "verify-" + [DateTimeOffset]::Now.ToUnixTimeMilliseconds()
    $readingBody = @{
        sourceSystem = "verify-platform"
        readings = @(
            @{
                externalEventId = $eventId
                sampleTime = [DateTimeOffset]::Now.ToString("o")
                externalDeviceId = "verify-meter-001"
                electricityKwh = 0.42
                waterTon = 0.03
                voltage = 221.5
                temperatureC = 26.2
                powerFactor = 0.91
                online = $true
            }
        )
    } | ConvertTo-Json -Depth 8

    $ingest = Invoke-RestMethod `
        -Method Post `
        -Uri "http://127.0.0.1:8081/api/ingest/readings" `
        -ContentType "application/json" `
        -Body $readingBody `
        -TimeoutSec 10

    $counterBaseId = "verify-counter-base-" + [DateTimeOffset]::Now.ToUnixTimeMilliseconds()
    $counterBaseBody = @{
        sourceSystem = "verify-platform"
        readings = @(
            @{
                externalEventId = $counterBaseId
                sampleTime = [DateTimeOffset]::Now.ToString("o")
                externalDeviceId = "verify-meter-001"
                cumulativeElectricityKwh = 1000.0
                cumulativeWaterTon = 200.0
                voltage = 221.0
                temperatureC = 26.0
                powerFactor = 0.91
                online = $true
            }
        )
    } | ConvertTo-Json -Depth 8

    $counterBase = Invoke-RestMethod `
        -Method Post `
        -Uri "http://127.0.0.1:8081/api/ingest/readings" `
        -ContentType "application/json" `
        -Body $counterBaseBody `
        -TimeoutSec 10

    Start-Sleep -Seconds 1
    $counterDeltaId = "verify-counter-delta-" + [DateTimeOffset]::Now.ToUnixTimeMilliseconds()
    $counterDeltaBody = @{
        sourceSystem = "verify-platform"
        readings = @(
            @{
                externalEventId = $counterDeltaId
                sampleTime = [DateTimeOffset]::Now.ToString("o")
                externalDeviceId = "verify-meter-001"
                cumulativeElectricityKwh = 1000.5
                cumulativeWaterTon = 200.2
                voltage = 221.0
                temperatureC = 26.0
                powerFactor = 0.91
                online = $true
            }
        )
    } | ConvertTo-Json -Depth 8

    $counterDelta = Invoke-RestMethod `
        -Method Post `
        -Uri "http://127.0.0.1:8081/api/ingest/readings" `
        -ContentType "application/json" `
        -Body $counterDeltaBody `
        -TimeoutSec 10

    Start-Sleep -Seconds 3
    $snapshot = Invoke-RestMethod -Uri "http://127.0.0.1:8081/api/dashboard/snapshot" -TimeoutSec 10

    [PSCustomObject]@{
        health = $health.status
        mappingReceived = $mapping.received
        mappingUpserted = $mapping.upserted
        ingestReceived = $ingest.received
        ingestInserted = $ingest.inserted
        ingestSkipped = $ingest.skipped
        ingestFailed = $ingest.failed
        counterBaseInserted = $counterBase.inserted
        counterDeltaInserted = $counterDelta.inserted
        snapshotGeneratedAt = $snapshot.generatedAt
        snapshotTotalDevices = $snapshot.summary.totalDevices
    } | ConvertTo-Json -Compress
} finally {
    if ($process -and -not $process.HasExited) {
        $process.Kill()
        $process.WaitForExit()
    }
}
