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
    $owner = New-SmokeSession 'Version smoke owner'
    $sessions += $owner
    $other = New-SmokeSession 'Version smoke other'
    $sessions += $other
    $auth = @{ Authorization = 'Bearer ' + $owner.accessToken }
    $otherAuth = @{ Authorization = 'Bearer ' + $other.accessToken }
    $tag = 'versions-smoke-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
    $created = Send-Json POST '/api/exercises' @{
        Authorization = $auth.Authorization
        'Idempotency-Key' = [guid]::NewGuid().ToString()
    } @{ title = $tag; rawStatement = 'Count contiguous subarrays with sum k.'; language = 'java'; entryMode = 'JAVA_METHOD' }
    Assert-True ($created.Status -eq 201) 'Draft creation failed.'
    $id = $created.Body.data.exerciseId
    $definition = New-Definition ($tag + ' confirmed')
    $saved = Send-Json PUT "/api/exercises/$id/draft" $auth @{
        baseDraftRevision = 1; title = $tag; rawStatement = $definition.statement; definition = $definition; extractionId = $null
    }
    Assert-True ($saved.Status -eq 200) 'Candidate definition save failed.'
    $initialCases = @(
        @{ input = @{ nums = @(1, 2, 1); k = 3 }; expectedProvided = $true; expected = 2;
           comparator = @{ type = 'EXACT_JSON'; ignoreOneFinalNewline = $false }; userConfirmed = $true },
        @{ input = @{ nums = @(-1, 0, 1); k = 0 }; expectedProvided = $false; expected = $null;
           comparator = @{ type = 'EXACT_JSON'; ignoreOneFinalNewline = $false }; userConfirmed = $false }
    )
    $confirmed = Send-Json POST "/api/exercises/$id/confirm" @{
        Authorization = $auth.Authorization; 'Idempotency-Key' = [guid]::NewGuid().ToString()
    } @{ baseDraftRevision = 2; baseExerciseVersion = $null; baseTestVersion = $null; confirmed = $true; initialTests = $initialCases }
    Assert-True ($confirmed.Status -eq 201 -and $confirmed.Body.data.testVersion -eq 1) 'First confirmation failed.'
    $oldCases = $confirmed.Body.data.testSet.cases
    $oldCaseId = $oldCases[0].caseId
    $initialRead = Send-Json GET "/api/exercises/$id/tests" $auth
    Assert-True ($initialRead.Status -eq 200 -and $initialRead.Body.data.exerciseVersion -eq 1 -and $initialRead.Body.data.testVersion -eq 1) 'Current tests were not readable.'

    $testBody = @{
        exerciseVersion = 1; baseTestVersion = 1
        cases = @(
            @{ caseId = $oldCaseId; input = @{ nums = @(1, -1, 1); k = 1 }; expectedProvided = $true; expected = 3;
               comparator = @{ type = 'EXACT_JSON'; ignoreOneFinalNewline = $false }; userConfirmed = $true },
            @{ input = @{ nums = @(0, 0); k = 0 }; expectedProvided = $true; expected = 3;
               comparator = @{ type = 'EXACT_JSON'; ignoreOneFinalNewline = $false }; userConfirmed = $true }
        )
    }
    $testsUpdated = Send-Json PUT "/api/exercises/$id/tests" $auth $testBody
    Assert-True ($testsUpdated.Status -eq 201) 'Independent test update failed.'
    Assert-True ($testsUpdated.Body.data.exerciseVersion -eq 1 -and $testsUpdated.Body.data.testVersion -eq 2) 'Test update changed the definition version or failed to advance the test version.'
    Assert-True (@($testsUpdated.Body.data.cases).Count -eq 2 -and $testsUpdated.Body.data.cases[0].caseId -eq $oldCaseId) 'Full replacement or retained case identifier failed.'
    Assert-True ($testsUpdated.Body.data.cases[0].expectedSource -eq 'USER' -and $testsUpdated.Body.data.cases[0].verificationStatus -eq 'USER_CONFIRMED') 'Updated user data has incorrect provenance.'
    $resource = Send-Json GET "/api/exercises/$id" $auth
    Assert-True ($resource.Body.data.currentExerciseVersion -eq 1 -and $resource.Body.data.currentTestVersion -eq 2 -and $resource.Body.data.draftRevision -eq 2) 'Test update changed the wrong version pointers.'
    $oldTests = Send-Json GET "/api/exercises/${id}/tests?exerciseVersion=1&testVersion=1" $auth
    Assert-True ($oldTests.Status -eq 200 -and $oldTests.Body.data.cases[0].expected -eq 2 -and $oldTests.Body.data.cases[1].expectedProvided -eq $false) 'Old tests were overwritten.'
    $stale = Send-Json PUT "/api/exercises/$id/tests" $auth $testBody
    Assert-True ($stale.Status -eq 409 -and $stale.Body.code -eq 'VERSION_CONFLICT') 'Stale test update was accepted.'

    $pendingDefinition = New-Definition ($tag + ' unconfirmed candidate')
    $pending = Send-Json PUT "/api/exercises/$id/draft" $auth @{
        baseDraftRevision = 2; title = $tag + ' pending title'; rawStatement = 'Unconfirmed raw statement.'
        definition = $pendingDefinition; extractionId = $null
    }
    Assert-True ($pending.Status -eq 200 -and $pending.Body.data.draftRevision -eq 3) 'Pending draft edit failed.'
    $draftBefore = Send-Json GET "/api/exercises/$id/draft" $auth
    $draftBeforeJson = $draftBefore.Body.data | ConvertTo-Json -Depth 30 -Compress

    $pageOne = Send-Json GET "/api/exercises/${id}/history?limit=1" $auth
    Assert-True ($pageOne.Status -eq 200 -and $pageOne.Body.data.hasMore -eq $true -and @($pageOne.Body.data.items).Count -eq 1) 'First history page is incorrect.'
    Assert-True ($pageOne.Body.data.items[0].eventType -eq 'TESTS_UPDATED') 'Newest history event is incorrect.'
    $cursor = [uri]::EscapeDataString($pageOne.Body.data.nextCursor)
    $pageTwo = Send-Json GET "/api/exercises/${id}/history?limit=1&cursor=$cursor" $auth
    Assert-True ($pageTwo.Status -eq 200 -and $pageTwo.Body.data.hasMore -eq $false -and $pageTwo.Body.data.items[0].eventType -eq 'CONFIRMED') 'Second history page is incorrect.'
    $wrongLimit = Send-Json GET "/api/exercises/${id}/history?limit=2&cursor=$cursor" $auth
    Assert-True ($wrongLimit.Status -eq 400) 'A history cursor was accepted with a changed page size.'
    foreach ($path in @("/api/exercises/$id/tests", "/api/exercises/$id/history", "/api/exercises/${id}/tests?exerciseVersion=1&testVersion=1")) {
        $forbidden = Send-Json GET $path $otherAuth
        Assert-True ($forbidden.Status -eq 404 -and $forbidden.Body.code -eq 'RESOURCE_NOT_FOUND') 'Another session could access private versions.'
    }
    $forbiddenUpdate = Send-Json PUT "/api/exercises/$id/tests" $otherAuth $testBody
    Assert-True ($forbiddenUpdate.Status -eq 404) 'Another session could update private tests.'

    $restoreHeaders = @{ Authorization = $auth.Authorization; 'Idempotency-Key' = [guid]::NewGuid().ToString() }
    $restoreBody = @{ fromExerciseVersion = 1; fromTestVersion = 1; baseExerciseVersion = 1; baseTestVersion = 2; confirmed = $true }
    $restored = Send-Json POST "/api/exercises/$id/restore" $restoreHeaders $restoreBody
    Assert-True ($restored.Status -eq 201 -and $restored.Body.data.exerciseVersion -eq 2 -and $restored.Body.data.testVersion -eq 3) 'Restore did not create a new version pair.'
    Assert-True ($restored.Body.data.restoredFrom.exerciseVersion -eq 1 -and $restored.Body.data.restoredFrom.testVersion -eq 1 -and $restored.Body.data.needsNewSubmission -eq $true) 'Restore provenance is incorrect.'
    $draftAfter = Send-Json GET "/api/exercises/$id/draft" $auth
    $draftAfterJson = $draftAfter.Body.data | ConvertTo-Json -Depth 30 -Compress
    Assert-True ($draftBeforeJson -ceq $draftAfterJson) 'Restore changed the pending draft.'
    $restoredResource = Send-Json GET "/api/exercises/$id" $auth
    Assert-True ($restoredResource.Body.data.title -eq $definition.title -and $restoredResource.Body.data.practiceStatus -eq 'NOT_STARTED') 'Restore selected the candidate or inherited a passed state.'
    Assert-True ($restoredResource.Body.data.capabilities.run -eq $false) 'Restore enabled execution unexpectedly.'
    $restoredTests = Send-Json GET "/api/exercises/$id/tests" $auth
    Assert-True ($restoredTests.Body.data.testVersion -eq 3 -and $restoredTests.Body.data.exerciseVersion -eq 2 -and @($restoredTests.Body.data.cases).Count -eq 2) 'Restored tests are incomplete.'
    $restoredCasesJson = $restoredTests.Body.data.cases | ConvertTo-Json -Depth 30 -Compress
    $oldCasesJson = $oldCases | ConvertTo-Json -Depth 30 -Compress
    Assert-True ($restoredCasesJson -ceq $oldCasesJson) 'Restore changed original test values or provenance.'
    $replay = Send-Json POST "/api/exercises/$id/restore" $restoreHeaders $restoreBody
    Assert-True ($replay.Status -eq 201 -and $replay.Body.data.testVersion -eq 3) 'Restore retry created another version.'
    $changedBody = @{ fromExerciseVersion = 1; fromTestVersion = 2; baseExerciseVersion = 1; baseTestVersion = 2; confirmed = $true }
    $changed = Send-Json POST "/api/exercises/$id/restore" $restoreHeaders $changedBody
    Assert-True ($changed.Status -eq 409 -and $changed.Body.code -eq 'IDEMPOTENCY_CONFLICT') 'Restore accepted different content with the same key.'
    $forbiddenRestore = Send-Json POST "/api/exercises/$id/restore" @{
        Authorization = $otherAuth.Authorization; 'Idempotency-Key' = [guid]::NewGuid().ToString()
    } $restoreBody
    Assert-True ($forbiddenRestore.Status -eq 404) 'Another session could restore private versions.'

    $cleared = Send-Json PUT "/api/exercises/$id/tests" $auth @{ exerciseVersion = 2; baseTestVersion = 3; cases = @() }
    Assert-True ($cleared.Status -eq 201 -and $cleared.Body.data.testVersion -eq 4 -and @($cleared.Body.data.cases).Count -eq 0) 'Empty test replacement failed.'
    $lateReplay = Send-Json POST "/api/exercises/$id/restore" $restoreHeaders $restoreBody
    Assert-True ($lateReplay.Status -eq 201 -and $lateReplay.Body.data.testVersion -eq 3) 'Late restore retry lost its original response.'
    $current = Send-Json GET "/api/exercises/$id/tests" $auth
    Assert-True ($current.Body.data.testVersion -eq 4 -and @($current.Body.data.cases).Count -eq 0) 'Late retry moved current pointers backwards.'
    $wrongPair = Send-Json GET "/api/exercises/${id}/tests?exerciseVersion=1&testVersion=3" $auth
    Assert-True ($wrongPair.Status -eq 409 -and $wrongPair.Body.code -eq 'TEST_VERSION_MISMATCH') 'A mismatched version pair was accepted.'
    $history = Send-Json GET "/api/exercises/${id}/history?limit=100" $auth
    Assert-True ($history.Status -eq 200 -and @($history.Body.data.items).Count -eq 4 -and $history.Body.data.hasMore -eq $false) 'Unexpected history count after idempotent restore.'
    $restoreEvent = @($history.Body.data.items | Where-Object eventType -eq 'RESTORED')
    Assert-True ($restoreEvent.Count -eq 1 -and $restoreEvent[0].exerciseVersion -eq 2 -and $restoreEvent[0].testVersion -eq 3 -and $restoreEvent[0].restoredFrom.testVersion -eq 1) 'Restore history does not identify its source and new pair.'
    $capabilities = Send-Json GET '/api/capabilities' $auth
    Assert-True ($capabilities.Status -eq 200 -and $capabilities.Body.data.features.exerciseVersionManagement -eq $true -and $capabilities.Body.data.features.customExercises -eq $false) 'Version management and full workflow capabilities are not distinguished.'
    Write-Host 'PASS: independent test updates, immutable snapshots, history pagination, restore, draft preservation, replay and ownership.'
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
