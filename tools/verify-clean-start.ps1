param([string]$ProjectName='kyrsach4_verify_zip', [switch]$NoCache)
$ErrorActionPreference='Stop'
if($ProjectName -notmatch '^kyrsach4_verify_[a-z0-9_]+$'){throw 'Use a distinct project name starting kyrsach4_verify_'}
$taskRoot=Split-Path -Parent $PSScriptRoot
$taskKeys=@('DB_PASSWORD','JWT_SECRET','ANALYTICS_TOKEN','COMPOSE_PARALLEL_LIMIT')
$taskPrevious=@{};foreach($taskKey in $taskKeys){$taskPrevious[$taskKey]=[Environment]::GetEnvironmentVariable($taskKey,'Process')}
function New-VerificationSecret { $taskBytes=New-Object byte[] 48;[Security.Cryptography.RandomNumberGenerator]::Fill($taskBytes);[Convert]::ToBase64String($taskBytes) }
function Invoke-Compose([string[]]$Arguments){
    & docker compose -p $ProjectName -f (Join-Path $taskRoot 'compose.yaml') -f (Join-Path $PSScriptRoot 'compose.isolated.yaml') @Arguments
    if($LASTEXITCODE -ne 0){throw 'Isolated Compose command failed'}
}
try {
    if(@(docker ps -aq --filter "label=com.docker.compose.project=$ProjectName").Count -or @(docker volume ls -q --filter "name=${ProjectName}_").Count){throw 'Project or its volumes already exist. Choose a new verification project; existing data is not overwritten.'}
    if(@(Get-NetTCPConnection -State Listen | Where-Object LocalPort -In @(25432,29092,28000,28080,28081)).Count){throw 'Verification ports are occupied; do not stop the working application to free them.'}
    $env:DB_PASSWORD=New-VerificationSecret;$env:JWT_SECRET=New-VerificationSecret;$env:ANALYTICS_TOKEN=New-VerificationSecret;$env:COMPOSE_PARALLEL_LIMIT='1'
    if($NoCache){Invoke-Compose @('build','--no-cache','backend','analytics','frontend')}
    else {Invoke-Compose @('build','backend','analytics','frontend')}
    Invoke-Compose @('up','-d','--wait','--wait-timeout','300')
    Write-Output "Verified start: http://127.0.0.1:28080/ ; project $ProjectName"
    Write-Output 'Create your own account. No default credentials. Secrets remain only in the running containers.'
    Write-Output 'Stop only these containers using docker stop <the project service names>. Volumes are retained.'
} finally {
    foreach($taskKey in $taskKeys){[Environment]::SetEnvironmentVariable($taskKey,$taskPrevious[$taskKey],'Process')}
}
