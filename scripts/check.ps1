param([string]$JavaHome)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot 'java-env.ps1')
Set-ProjectJava -RepositoryRoot $repo -JavaHome $JavaHome
Push-Location $repo
try {
    & .\mvnw.cmd --batch-mode verify
    if ($LASTEXITCODE -ne 0) { throw 'Java verification failed.' }
    Push-Location 'frontend'
    try {
        & npm.cmd ci
        if ($LASTEXITCODE -ne 0) { throw 'npm ci failed.' }
        & npm.cmd run test
        if ($LASTEXITCODE -ne 0) { throw 'Frontend tests failed.' }
        & npm.cmd run build
        if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
    } finally { Pop-Location }
} finally { Pop-Location }
