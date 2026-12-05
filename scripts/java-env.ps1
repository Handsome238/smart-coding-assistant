function Set-ProjectJava {
    param([string]$RepositoryRoot, [string]$JavaHome)
    $ErrorActionPreference = 'Stop'
    if (-not $JavaHome) {
        $localHint = Join-Path $RepositoryRoot '.local/java-home.txt'
        if (Test-Path -LiteralPath $localHint) {
            $JavaHome = (Get-Content -LiteralPath $localHint -Raw).Trim()
        } else {
            $JavaHome = $env:JAVA_HOME
        }
    }
    if (-not $JavaHome) { throw 'Set JAVA_HOME to JDK 21, or pass -JavaHome.' }
    $javaPath = Join-Path $JavaHome 'bin/java.exe'
    if (-not (Test-Path -LiteralPath $javaPath)) { throw "Java not found: $javaPath" }
    $version = (& $javaPath -version 2>&1 | Out-String)
    if ($version -notmatch 'version "21[\.\"]') { throw 'This project requires JDK 21. See README.md.' }
    $env:JAVA_HOME = $JavaHome
    $env:PATH = (Join-Path $JavaHome 'bin') + [IO.Path]::PathSeparator + $env:PATH
    # Maven does not automatically use HTTP(S)_PROXY. Preserve explicit JVM options.
    if ($env:MAVEN_OPTS -notmatch 'proxyHost') {
        $proxyValue = if ($env:HTTPS_PROXY) { $env:HTTPS_PROXY } else { $env:HTTP_PROXY }
        if ($proxyValue) {
            $proxy = [uri]$proxyValue
            if ($proxy.Scheme -eq 'http' -and -not $proxy.UserInfo) {
                $env:MAVEN_OPTS = ($env:MAVEN_OPTS + " -Dhttps.proxyHost=$($proxy.Host) -Dhttps.proxyPort=$($proxy.Port) -Dhttp.proxyHost=$($proxy.Host) -Dhttp.proxyPort=$($proxy.Port)").Trim()
            }
        }
    }
    Write-Host "Using JDK 21: $JavaHome"
}
