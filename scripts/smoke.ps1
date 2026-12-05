param([string]$BackendUrl = 'http://127.0.0.1:8080', [string]$RunnerUrl = 'http://127.0.0.1:8081')
$ErrorActionPreference = 'Stop'
function Assert-True([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}
$health = Invoke-RestMethod "$BackendUrl/actuator/health"
Assert-True ($health.status -eq 'UP') 'Backend is not healthy.'
$runnerHealth = Invoke-RestMethod "$RunnerUrl/actuator/health"
Assert-True ($runnerHealth.status -eq 'UP') 'Runner is not healthy.'
$headers = @{
    'X-Client-Id' = [guid]::NewGuid().ToString()
    'Idempotency-Key' = [guid]::NewGuid().ToString()
    'X-Request-Id' = [guid]::NewGuid().ToString()
}
$body = @{displayName = 'Smoke learner'} | ConvertTo-Json -Compress
$created = Invoke-RestMethod "$BackendUrl/api/sessions" -Method Post -Headers $headers -ContentType 'application/json' -Body $body
$auth = @{Authorization = 'Bearer ' + $created.data.accessToken}
try {
    $replayed = Invoke-RestMethod "$BackendUrl/api/sessions" -Method Post -Headers $headers -ContentType 'application/json' -Body $body
    Assert-True ($created.data.sessionId -eq $replayed.data.sessionId) 'Idempotent replay created another session.'
    Assert-True ($created.data.accessToken -eq $replayed.data.accessToken) 'Idempotent replay changed the token.'
    $current = Invoke-RestMethod "$BackendUrl/api/sessions/current" -Headers $auth
    Assert-True ($current.data.learnerId -eq $created.data.learnerId) 'Session identity mismatch.'
    $cap = Invoke-RestMethod "$BackendUrl/api/capabilities" -Headers $auth
    $java = $cap.data.languages | Where-Object id -eq 'java'
    Assert-True ($java.enabled -and -not $java.run -and -not $java.trace) 'Unimplemented Java execution was enabled.'
    Assert-True (-not $cap.data.features.counterexample -and -not $cap.data.features.exerciseExtraction) 'Unimplemented model/search features were enabled.'
    Write-Host 'PASS: health, session, idempotency, authentication, capabilities.'
} finally {
    $revoked = Invoke-RestMethod "$BackendUrl/api/sessions/current" -Method Delete -Headers $auth
    Assert-True ($revoked.data.revoked -eq $true) 'Session was not revoked.'
}
Write-Host 'PASS: session revoked. No access tokens were printed.'
