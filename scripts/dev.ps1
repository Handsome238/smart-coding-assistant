param(
    [Parameter(Mandatory = $true, Position = 0)]
    [ValidateSet('backend', 'runner', 'frontend')]
    [string]$Service,
    [string]$JavaHome
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
Push-Location $repo
try {
    if ($Service -eq 'frontend') {
        Push-Location 'frontend'
        try { & npm.cmd run dev } finally { Pop-Location }
    } else {
        . (Join-Path $PSScriptRoot 'java-env.ps1')
        Set-ProjectJava -RepositoryRoot $repo -JavaHome $JavaHome
        $module = if ($Service -eq 'backend') { 'backend' } else { 'runner-java' }
        & .\mvnw.cmd -pl $module spring-boot:run
    }
    if ($LASTEXITCODE -ne 0) { throw "Service exited with code $LASTEXITCODE" }
} finally { Pop-Location }
