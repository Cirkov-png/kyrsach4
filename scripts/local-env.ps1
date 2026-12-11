# Dot-source this script in the terminal that will launch Docker or Maven.
if (-not $env:ANALYTICS_TOKEN) {
    $analyticsLabel = docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}' kyrsach4-analytics-1 2>$null
    if ($LASTEXITCODE -eq 0 -and $analyticsLabel -eq 'kyrsach4') {
        $analyticsEnv = docker inspect --format '{{json .Config.Env}}' kyrsach4-analytics-1 | ConvertFrom-Json
        $analyticsEntry = $analyticsEnv | Where-Object { $_.StartsWith('ANALYTICS_TOKEN=') } | Select-Object -First 1
        if ($analyticsEntry) { $env:ANALYTICS_TOKEN = $analyticsEntry.Substring('ANALYTICS_TOKEN='.Length) }
    }
    if (-not $env:ANALYTICS_TOKEN) {
        $analyticsBytes = New-Object byte[] 48
        $analyticsGenerator = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $analyticsGenerator.GetBytes($analyticsBytes); $env:ANALYTICS_TOKEN = [Convert]::ToBase64String($analyticsBytes) }
        finally { $analyticsGenerator.Dispose() }
    }
}
if (-not $env:DB_PASSWORD) {
    $label = docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}' kyrsach4-postgres-1 2>$null
    if ($LASTEXITCODE -eq 0 -and $label -eq 'kyrsach4') {
        $containerEnv = docker inspect --format '{{json .Config.Env}}' kyrsach4-postgres-1 | ConvertFrom-Json
        $entry = $containerEnv | Where-Object { $_.StartsWith('POSTGRES_PASSWORD=') } | Select-Object -First 1
        if ($entry) {
            $env:DB_PASSWORD = $entry.Substring('POSTGRES_PASSWORD='.Length)
        }
    }
    if (-not $env:DB_PASSWORD) {
        $password = Read-Host 'Пароль PostgreSQL для тома kyrsach4' -AsSecureString
        $env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
    }
}
if (-not $env:DB_PASSWORD) {
    throw 'Пароль PostgreSQL не задан'
}

if (-not $env:JWT_SECRET) {
    $secretBytes = New-Object byte[] 48
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($secretBytes)
        $env:JWT_SECRET = [Convert]::ToBase64String($secretBytes)
    } finally {
        $generator.Dispose()
    }
}
