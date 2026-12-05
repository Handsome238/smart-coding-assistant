param([string]$BackendUrl = 'http://127.0.0.1:8080')
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$http = [System.Net.Http.HttpClient]::new()
$http.Timeout = [TimeSpan]::FromSeconds(20)
$BackendUrl = $BackendUrl.TrimEnd('/')

function Assert-True([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Send-Json {
    param([string]$Method, [string]$Path, [hashtable]$Headers = @{}, [object]$Body = $null)
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($Method), $BackendUrl + $Path)
    $response = $null
    try {
        foreach ($name in $Headers.Keys) { $request.Headers.TryAddWithoutValidation($name, [string]$Headers[$name]) | Out-Null }
        $request.Headers.Add('X-Request-Id', [guid]::NewGuid().ToString())
        if ($null -ne $Body) {
            $json = $Body | ConvertTo-Json -Depth 30 -Compress
            $request.Content = [System.Net.Http.StringContent]::new($json, [Text.Encoding]::UTF8, 'application/json')
        }
        $response = $http.SendAsync($request).GetAwaiter().GetResult()
        $content = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        return [pscustomobject]@{ Status = [int]$response.StatusCode; Body = ($content | ConvertFrom-Json) }
    } finally {
        if ($null -ne $response) { $response.Dispose() }
        $request.Dispose()
    }
}

function New-SmokeSession([string]$DisplayName) {
    $reply = Send-Json POST '/api/sessions' @{
        'X-Client-Id' = [guid]::NewGuid().ToString()
        'Idempotency-Key' = [guid]::NewGuid().ToString()
    } @{ displayName = $DisplayName }
    Assert-True ($reply.Status -eq 201) 'Could not create a temporary session.'
    return $reply.Body.data
}

$sessions = @()
$cleanupSucceeded = $true
try {
    $first = New-SmokeSession 'Draft smoke A'
    $sessions += $first
    $second = New-SmokeSession 'Draft smoke B'
    $sessions += $second
    $auth = @{ Authorization = 'Bearer ' + $first.accessToken }
    $otherAuth = @{ Authorization = 'Bearer ' + $second.accessToken }
    $key = [guid]::NewGuid().ToString()
    $createHeaders = @{ Authorization = $auth.Authorization; 'Idempotency-Key' = $key }
    $tag = 'draft-smoke-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
    $createBody = [ordered]@{
        title = $tag + ' literal%_case'
        rawStatement = 'Count non-empty contiguous subarrays with sum k. Negative values are allowed.'
        language = 'java'
        entryMode = 'JAVA_METHOD'
    }
    $created = Send-Json POST '/api/exercises' $createHeaders $createBody
    Assert-True ($created.Status -eq 201 -and $created.Body.data.status -eq 'DRAFT') 'Draft creation failed.'
    Assert-True ($created.Body.data.draftRevision -eq 1) 'Initial draft revision must be one.'
    Assert-True ($null -eq $created.Body.data.currentExerciseVersion -and $null -eq $created.Body.data.currentTestVersion) 'Creating a draft must not confirm versions.'
    $id = $created.Body.data.exerciseId
    $replay = Send-Json POST '/api/exercises' $createHeaders $createBody
    Assert-True ($replay.Status -eq 201 -and $replay.Body.data.exerciseId -eq $id) 'Idempotent retry created another exercise.'
    $changed = [ordered]@{ title = $tag + ' changed'; rawStatement = $createBody.rawStatement; language = 'java'; entryMode = 'JAVA_METHOD' }
    $conflictingCreate = Send-Json POST '/api/exercises' $createHeaders $changed
    Assert-True ($conflictingCreate.Status -eq 409 -and $conflictingCreate.Body.code -eq 'IDEMPOTENCY_CONFLICT') 'Changed creation content was not rejected.'

    $detail = Send-Json GET "/api/exercises/$id" $auth
    Assert-True ($detail.Status -eq 200 -and $detail.Body.data.ownerLearnerId -eq $first.learnerId) 'Exercise detail does not belong to the current session.'
    Assert-True ($detail.Body.data.practiceStatus -eq 'NOT_STARTED' -and $null -eq $detail.Body.data.definition) 'An unconfirmed draft must not have a confirmed definition or practice outcome.'
    $draft = Send-Json GET "/api/exercises/$id/draft" $auth
    Assert-True ($draft.Status -eq 200 -and $draft.Body.data.rawStatement -eq $createBody.rawStatement) 'Original statement was not preserved.'
    $updateBody = [ordered]@{
        baseDraftRevision = 1
        title = $createBody.title + ' revised'
        rawStatement = $createBody.rawStatement + ' The array may be empty.'
        definition = $null
        extractionId = $null
    }
    $updated = Send-Json PUT "/api/exercises/$id/draft" $auth $updateBody
    Assert-True ($updated.Status -eq 200 -and $updated.Body.data.draftRevision -eq 2) 'Draft update did not increment the revision.'
    $stale = Send-Json PUT "/api/exercises/$id/draft" $auth $updateBody
    Assert-True ($stale.Status -eq 409 -and $stale.Body.code -eq 'VERSION_CONFLICT') 'A stale revision overwrote the draft.'
    $reread = Send-Json GET "/api/exercises/$id/draft" $auth
    Assert-True ($reread.Body.data.draftRevision -eq 2 -and $reread.Body.data.rawStatement -eq $updateBody.rawStatement) 'Conflict changed saved draft content.'

    foreach ($path in @("/api/exercises/$id", "/api/exercises/$id/draft")) {
        $forbidden = Send-Json GET $path $otherAuth
        Assert-True ($forbidden.Status -eq 404 -and $forbidden.Body.code -eq 'RESOURCE_NOT_FOUND') 'Another session could read a private exercise.'
    }
    $updateBody.baseDraftRevision = 2
    $forbiddenWrite = Send-Json PUT "/api/exercises/$id/draft" $otherAuth $updateBody
    Assert-True ($forbiddenWrite.Status -eq 404 -and $forbiddenWrite.Body.code -eq 'RESOURCE_NOT_FOUND') 'Another session could modify a private exercise.'

    $decoyBody = [ordered]@{ title = $tag + ' literalXYcase'; rawStatement = 'Decoy for literal title filtering.'; language = 'java'; entryMode = 'JAVA_MAIN' }
    $decoy = Send-Json POST '/api/exercises' @{ Authorization = $auth.Authorization; 'Idempotency-Key' = [guid]::NewGuid().ToString() } $decoyBody
    Assert-True ($decoy.Status -eq 201) 'Could not prepare the title-filter check.'
    $encodedQuery = [uri]::EscapeDataString('literal%_')
    $list = Send-Json GET "/api/exercises?status=DRAFT&limit=20&q=$encodedQuery" $auth
    Assert-True ($list.Status -eq 200 -and @($list.Body.data.items).Count -eq 1) 'Title filtering treated percent or underscore as a wildcard.'
    Assert-True ($list.Body.data.items[0].exerciseId -eq $id -and -not $list.Body.data.hasMore) 'Title filtering returned the wrong exercise.'
    $otherList = Send-Json GET '/api/exercises' $otherAuth
    Assert-True ($otherList.Status -eq 200 -and @($otherList.Body.data.items).Count -eq 0) 'A private exercise appeared in another session list.'
    $capabilities = Send-Json GET '/api/capabilities' $auth
    Assert-True ($capabilities.Body.data.features.customExerciseDrafts -eq $true -and $capabilities.Body.data.features.customExercises -eq $false) 'Draft capability and full workflow capability are not distinguished.'
    Write-Host 'PASS: creation, idempotency, reads, update, revision conflict, ownership and literal title search.'
} finally {
    foreach ($session in $sessions) {
        try {
            $revoked = Send-Json DELETE '/api/sessions/current' @{ Authorization = 'Bearer ' + $session.accessToken }
            if ($revoked.Status -ne 200 -and $revoked.Status -ne 401) {
                $cleanupSucceeded = $false
                Write-Warning 'A temporary session could not be revoked.'
            }
        } catch {
            $cleanupSucceeded = $false
            Write-Warning 'A temporary session could not be revoked; no credential was printed.'
        }
    }
    $http.Dispose()
}
if ($cleanupSucceeded) { Write-Host 'Temporary sessions revoked. Test drafts remain in the development database; no tokens were printed.' }
