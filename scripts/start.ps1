param([switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    . "$PSScriptRoot\local-env.ps1"
    if ($SkipBuild) { docker compose up -d } else { docker compose up --build -d }
    if ($LASTEXITCODE -ne 0) { throw 'Docker Compose не запустился' }
    $ready = $false
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        try {
            $health = Invoke-RestMethod -Uri 'http://127.0.0.1:18081/actuator/health' -TimeoutSec 3
            if ($health.status -eq 'UP') { $ready = $true; break }
        } catch { }
        Start-Sleep -Seconds 2
    }
    if (-not $ready) { throw 'API не прошёл проверку состояния. Проверьте docker compose logs backend' }
    Write-Output 'Приложение: http://127.0.0.1:18080/'
    Write-Output 'Java API: http://127.0.0.1:18081/actuator/health'
    Write-Output 'Python: http://127.0.0.1:18000/health'
} finally { Pop-Location }
