param(
    [string]$Password = $env:MYSQL_PASSWORD,
    [double]$Interval = 2
)

if (-not $Password) {
    $Password = "030806"
}

$Python = "C:\Users\xutao\.cache\codex-runtimes\codex-primary-runtime\dependencies\python\python.exe"
if (-not (Test-Path $Python)) {
    $Python = "python"
}

Set-Location $PSScriptRoot
& $Python "scripts\simulate_data_source.py" --interval $Interval --password $Password
