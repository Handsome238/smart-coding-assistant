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

function New-Definition([string]$Title) {
    return [ordered]@{
        title = $Title
        statement = 'Count non-empty contiguous subarrays with sum k. Negative values and an empty array are allowed.'
        entrySpec = [ordered]@{
            mode = 'JAVA_METHOD'
            className = 'Solution'
            methodName = 'countSubarrays'
            parameters = @(@{ name = 'nums'; type = 'int[]' }, @{ name = 'k'; type = 'int' })
            returnType = 'int'
        }
        inputSchema = [ordered]@{
            type = 'object'
            properties = [ordered]@{
                nums = @{ type = 'array'; items = @{ type = 'integer'; minimum = -1000; maximum = 1000 }; minItems = 0; maxItems = 200 }
                k = @{ type = 'integer'; minimum = -200000; maximum = 200000 }
            }
            required = @('nums', 'k')
            additionalProperties = $false
        }
        outputSchema = @{ type = 'integer'; minimum = 0; maximum = 20100 }
        constraints = @('Subarrays are non-empty and contiguous.', 'The empty array returns zero.')
        constraintsConfirmed = $true
        constraintSchema = $null
    }
}

$sessions = @()
$cleanupSucceeded = $true
try {
    $first = New-SmokeSession 'Confirmation smoke A'
    $sessions += $first
    $second = New-SmokeSession 'Confirmation smoke B'
    $sessions += $second
    $auth = @{ Authorization = 'Bearer ' + $first.accessToken }
    $otherAuth = @{ Authorization = 'Bearer ' + $second.accessToken }
    $tag = 'confirm-smoke-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
    $created = Send-Json POST '/api/exercises' @{
        Authorization = $auth.Authorization
        'Idempotency-Key' = [guid]::NewGuid().ToString()
    } @{
        title = $tag
        rawStatement = 'Count non-empty contiguous subarrays with sum k.'
        language = 'java'
        entryMode = 'JAVA_METHOD'
    }
    Assert-True ($created.Status -eq 201 -and $created.Body.data.draftRevision -eq 1) 'Draft creation failed.'
    $id = $created.Body.data.exerciseId
    $definition = New-Definition ($tag + ' confirmed title')
    $updated = Send-Json PUT "/api/exercises/$id/draft" $auth @{
        baseDraftRevision = 1
        title = $tag + ' draft title'
        rawStatement = $definition.statement
        definition = $definition
        extractionId = $null
    }
    Assert-True ($updated.Status -eq 200 -and $updated.Body.data.draftRevision -eq 2) 'Definition was not saved as draft revision two.'

    $confirmHeaders = @{ Authorization = $auth.Authorization; 'Idempotency-Key' = [guid]::NewGuid().ToString() }
    $confirmBody = [ordered]@{
        baseDraftRevision = 2
        baseExerciseVersion = $null
        baseTestVersion = $null
        confirmed = $true
        initialTests = @(
            [ordered]@{
                input = @{ nums = @(1, 2, 1); k = 3 }
                expectedProvided = $true
                expected = 2
                comparator = @{ type = 'EXACT_JSON'; ignoreOneFinalNewline = $false }
                userConfirmed = $true
            },
            [ordered]@{
                input = @{ nums = @(-1, 0, 1); k = 0 }
                expectedProvided = $false
                expected = $null
                comparator = @{ type = 'EXACT_JSON'; ignoreOneFinalNewline = $false }
                userConfirmed = $false
            }
        )
    }
    $confirmed = Send-Json POST "/api/exercises/$id/confirm" $confirmHeaders $confirmBody
    Assert-True ($confirmed.Status -eq 201) 'First confirmation failed.'
    $snapshot = $confirmed.Body.data
    Assert-True ($snapshot.exerciseVersion -eq 1 -and $snapshot.testVersion -eq 1) 'First confirmation must create versions one/one.'
    Assert-True ($snapshot.definition.title -eq $definition.title) 'Confirmation did not use the saved definition.'
    Assert-True (@($snapshot.testSet.cases).Count -eq 2) 'The confirmed test collection is incomplete.'
    $case = $snapshot.testSet.cases[0]
    Assert-True ($case.expectedSource -eq 'USER' -and $case.verificationStatus -eq 'USER_CONFIRMED' -and $case.comparisonEligible -eq $true) 'User expectations have incorrect provenance.'
    $observation = $snapshot.testSet.cases[1]
    Assert-True ($null -eq $observation.expectedSource -and $observation.verificationStatus -eq 'UNVERIFIED' -and $observation.comparisonEligible -eq $false) 'An observation was incorrectly made comparable.'
    Assert-True ($snapshot.capabilities.compile -eq $false -and $snapshot.capabilities.run -eq $false -and $snapshot.capabilities.userTests -eq $false) 'Confirmation unexpectedly enabled execution.'

    $replay = Send-Json POST "/api/exercises/$id/confirm" $confirmHeaders $confirmBody
    Assert-True ($replay.Status -eq 201 -and $replay.Body.data.testSet.cases[0].caseId -eq $case.caseId) 'Idempotent retry created a new snapshot.'
    $changedBody = [ordered]@{ baseDraftRevision = 2; baseExerciseVersion = $null; baseTestVersion = $null; confirmed = $true; initialTests = @() }
    $conflict = Send-Json POST "/api/exercises/$id/confirm" $confirmHeaders $changedBody
    Assert-True ($conflict.Status -eq 409 -and $conflict.Body.code -eq 'IDEMPOTENCY_CONFLICT') 'Changed content with the same key was not rejected.'
    $stale = Send-Json POST "/api/exercises/$id/confirm" @{
        Authorization = $auth.Authorization
        'Idempotency-Key' = [guid]::NewGuid().ToString()
    } $confirmBody
    Assert-True ($stale.Status -eq 409 -and $stale.Body.code -eq 'VERSION_CONFLICT') 'A stale confirmation baseline was accepted.'
    foreach ($path in @("/api/exercises/$id", "/api/exercises/${id}?exerciseVersion=1&testVersion=1")) {
        $forbidden = Send-Json GET $path $otherAuth
        Assert-True ($forbidden.Status -eq 404 -and $forbidden.Body.code -eq 'RESOURCE_NOT_FOUND') 'Another session could read private versions.'
    }
    $forbiddenWrite = Send-Json POST "/api/exercises/$id/confirm" @{
        Authorization = $otherAuth.Authorization
        'Idempotency-Key' = [guid]::NewGuid().ToString()
    } $confirmBody
    Assert-True ($forbiddenWrite.Status -eq 404 -and $forbiddenWrite.Body.code -eq 'RESOURCE_NOT_FOUND') 'Another session could confirm a private exercise.'

    $detail = Send-Json GET "/api/exercises/$id" $auth
    Assert-True ($detail.Status -eq 200 -and $detail.Body.data.status -eq 'CONFIRMED' -and $detail.Body.data.draftRevision -eq 2) 'Confirmation changed the draft revision or did not update the resource status.'
    Assert-True ($detail.Body.data.title -eq $definition.title -and $detail.Body.data.practiceStatus -eq 'NOT_STARTED') 'Confirmed title or practice state is incorrect.'
    $secondDefinition = New-Definition ($tag + ' revised definition')
    $edited = Send-Json PUT "/api/exercises/$id/draft" $auth @{
        baseDraftRevision = 2
        title = $tag + ' second draft'
        rawStatement = $secondDefinition.statement
        definition = $secondDefinition
        extractionId = $null
    }
    Assert-True ($edited.Status -eq 200 -and $edited.Body.data.draftRevision -eq 3) 'The confirmed exercise draft could not be edited.'
    $unchanged = Send-Json GET "/api/exercises/$id" $auth
    Assert-True ($unchanged.Body.data.currentExerciseVersion -eq 1 -and $unchanged.Body.data.definition.title -eq $definition.title) 'Editing a draft mutated the confirmed definition.'

    $reconfirmed = Send-Json POST "/api/exercises/$id/confirm" @{
        Authorization = $auth.Authorization
        'Idempotency-Key' = [guid]::NewGuid().ToString()
    } @{ baseDraftRevision = 3; baseExerciseVersion = 1; baseTestVersion = 1; confirmed = $true; initialTests = @() }
    Assert-True ($reconfirmed.Status -eq 201 -and $reconfirmed.Body.data.exerciseVersion -eq 2 -and $reconfirmed.Body.data.testVersion -eq 2) 'Reconfirmation did not create versions two/two.'
    Assert-True (@($reconfirmed.Body.data.testSet.cases).Count -eq 0) 'Reconfirmation silently inherited previous tests.'
    $current = Send-Json GET "/api/exercises/$id" $auth
    Assert-True ($current.Status -eq 200 -and $current.Body.data.draftRevision -eq 3 -and $current.Body.data.title -eq $secondDefinition.title) 'Current detail did not select the new snapshot.'
    $history = Send-Json GET "/api/exercises/${id}?exerciseVersion=1&testVersion=1" $auth
    Assert-True ($history.Status -eq 200 -and $history.Body.data.title -eq $definition.title) 'Historical detail returned the new title.'
    Assert-True ($history.Body.data.currentExerciseVersion -eq 2 -and $history.Body.data.currentTestVersion -eq 2) 'Historical detail lost the current version pointers.'
    Assert-True ($history.Body.data.testSet.exerciseVersion -eq 1 -and $history.Body.data.testSet.testVersion -eq 1 -and @($history.Body.data.testSet.cases).Count -eq 2) 'Historical tests changed after reconfirmation.'
    Assert-True ($history.Body.data.testSet.cases[0].caseId -eq $case.caseId -and $history.Body.data.testSet.cases[0].expected -eq 2) 'The original test snapshot was mutated.'
    $mismatch = Send-Json GET "/api/exercises/${id}?exerciseVersion=1&testVersion=2" $auth
    Assert-True ($mismatch.Status -eq 409 -and $mismatch.Body.code -eq 'TEST_VERSION_MISMATCH') 'An invalid historical version pair was accepted.'
    $oldReplay = Send-Json POST "/api/exercises/$id/confirm" $confirmHeaders $confirmBody
    Assert-True ($oldReplay.Status -eq 201 -and $oldReplay.Body.data.exerciseVersion -eq 1 -and $oldReplay.Body.data.testVersion -eq 1) 'Retrying the original action did not preserve its response.'
    $capabilities = Send-Json GET '/api/capabilities' $auth
    Assert-True ($capabilities.Status -eq 200 -and $capabilities.Body.data.features.exerciseConfirmation -eq $true -and $capabilities.Body.data.features.customExercises -eq $false) 'Confirmation and full workflow capabilities are not distinguished.'
    Write-Host 'PASS: confirmation, provenance, replay, conflicts, ownership, reconfirmation and immutable history.'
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
if ($cleanupSucceeded) { Write-Host 'Temporary sessions revoked. Test data remains in the development database; no tokens were printed.' }
