param([switch]$SkipBrowser, [switch]$LiveProviders, [switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
$originalDatabaseUrl = $env:DB_URL
$originalIntegration = $env:KYRSACH_INTEGRATION_TESTS
$originalPipeline = $env:KYRSACH_PIPELINE_TESTS
$originalLiveProviders = $env:KYRSACH_CONNECTOR_LIVE
function Invoke-Checked([string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Проверка завершилась ошибкой: $Executable" }
}
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    & "$PSScriptRoot\start.ps1" -SkipBuild:$SkipBuild
    foreach ($testDatabase in @('kyrsach4_complete_it', 'kyrsach4_pipeline_it')) {
        $exists = docker compose exec -T postgres psql -U kyrsach4 -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='$testDatabase'"
        if ($LASTEXITCODE -ne 0) { throw 'Не удалось проверить тестовую базу' }
        if ($exists -ne '1') { Invoke-Checked docker @('compose','exec','-T','postgres','createdb','-U','kyrsach4',$testDatabase) }
    }
    if (-not (Test-Path -LiteralPath 'analytics/.venv/Scripts/python.exe')) {
        Invoke-Checked py @('-3.12','-m','venv','analytics/.venv')
    }
    Invoke-Checked './analytics/.venv/Scripts/python.exe' @('-m','pip','install','-r','analytics/requirements-dev.txt')
    Push-Location analytics
    try { Invoke-Checked './.venv/Scripts/python.exe' @('-m','pytest','-q','tests') }
    finally { Pop-Location }
    $env:DB_URL = 'jdbc:postgresql://127.0.0.1:15432/kyrsach4_complete_it'
    $env:KYRSACH_INTEGRATION_TESTS = 'true'
    $env:KYRSACH_PIPELINE_TESTS = 'true'
    Push-Location backend
    try { Invoke-Checked './mvnw.cmd' @('-B','-ntp','clean','verify','-Dspring.test.mockmvc.print=none') }
    finally { Pop-Location }
    Push-Location frontend
    try {
        Invoke-Checked npm.cmd @('ci')
        Invoke-Checked npm.cmd @('test')
        Invoke-Checked npm.cmd @('run','build')
        Invoke-Checked npm.cmd @('audit','--audit-level=moderate')
        if (-not $SkipBrowser) {
            Invoke-Checked npx.cmd @('playwright','install','chromium')
            Invoke-Checked npx.cmd @('playwright','test')
        }
    } finally { Pop-Location }
    if ($LiveProviders) {
        $env:KYRSACH_CONNECTOR_LIVE = 'true'
        Push-Location backend
        try { Invoke-Checked './mvnw.cmd' @('-B','-ntp','-Dtest=OfficialProviderProbeTest','test') }
        finally { Pop-Location }
    }
    Write-Output 'Все выбранные проверки выполнены успешно.'
} finally {
    $env:DB_URL = $originalDatabaseUrl
    $env:KYRSACH_INTEGRATION_TESTS = $originalIntegration
    $env:KYRSACH_PIPELINE_TESTS = $originalPipeline
    $env:KYRSACH_CONNECTOR_LIVE = $originalLiveProviders
    Pop-Location
}
