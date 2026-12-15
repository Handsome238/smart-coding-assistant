param([string]$BackendUrl = 'http://127.0.0.1:8080', [switch]$CheckModel)
$ErrorActionPreference = 'Stop'

function Invoke-WorkspaceRequest([string]$Method, [string]$Route, $Payload = $null) {
    $requestHeaders = @{}
    if ($authHeader) { $requestHeaders.Authorization = $authHeader }
    if ($Method -eq 'Post') { $requestHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString() }
    if ($Route -eq 'sessions') { $requestHeaders['X-Client-Id'] = [guid]::NewGuid().ToString() }
    $options = @{ Uri = "$BackendUrl/api/$Route"; Method = $Method; Headers = $requestHeaders; TimeoutSec = 10 }
    if ($null -ne $Payload) {
        $options.ContentType = 'application/json'
        $options.Body = [Text.Encoding]::UTF8.GetBytes(($Payload | ConvertTo-Json -Compress -Depth 12))
    }
    $response = Invoke-RestMethod @options
    if ($response.code -ne 'OK') { throw "Unexpected response for $Route" }
    return $response.data
}

function Wait-WorkspaceTask($Accepted) {
    $end = [DateTime]::UtcNow.AddSeconds(130)
    do {
        $task = Invoke-WorkspaceRequest Get "tasks/$($Accepted.taskId)"
        if ($task.state -eq 'SUCCEEDED') { return $task }
        if ($task.finishedAt) { throw "Task $($task.taskId) ended with $($task.state) $($task.error.code)" }
        Start-Sleep -Milliseconds 1000
    } while ([DateTime]::UtcNow -lt $end)
    throw "Timeout waiting for task $($Accepted.taskId)"
}

$authHeader = $null
$account = Invoke-WorkspaceRequest Post 'sessions' @{ displayName = 'Workspace test' }
$authHeader = 'Bearer ' + $account.accessToken
try {
    $context = @{ sourceType = 'FREE_CODE'; problemId = $null; problemVersion = $null
        exerciseId = $null; exerciseVersion = $null; testVersion = $null }
    $spec = @{ mode = 'JAVA_MAIN'; className = 'Main'; methodName = 'main'; returnType = 'void'
        parameters = @(@{name = 'args'; type = 'String[]'}) }
    $program = $context + @{language = 'java'; entrySpec = $spec
        source = 'public class Main { public static void main(String[] args) { System.out.println(42); } }'}
    $lookup = Invoke-WorkspaceRequest Get 'drafts/lookup?sourceType=FREE_CODE&language=java'
    if ($lookup.exists -or $lookup.revision -ne 0) { throw 'Unexpected pre-existing draft' }
    $draft = Invoke-WorkspaceRequest Put "drafts/$($lookup.draftKey)" ($program + @{baseRevision = 0})
    $saved = Invoke-WorkspaceRequest Get "drafts/$($lookup.draftKey)"
    if ($draft.revision -ne 1 -or $saved.source -ne $program.source) { throw 'Draft mismatch' }
    $sub = Invoke-WorkspaceRequest Post 'submissions' $program
    $sid = $sub.submissionId
    $savedInput = Invoke-WorkspaceRequest Post "submissions/$sid/inputs" @{value = @{stdin = '42'}}
    $loadedInput = Invoke-WorkspaceRequest Get "inputs/$($savedInput.inputRef)"
    if ($loadedInput.submissionId -ne $sid -or $loadedInput.value.stdin -ne '42') { throw 'Input mismatch' }
    $list = Invoke-WorkspaceRequest Get 'submissions?sourceType=FREE_CODE'
    if ($list.items[0].codeHash -ne $sub.codeHash -or $list.items[0].source) { throw 'Submission summary mismatch' }
    Write-Host 'PASS: lookup, draft, fixed submission, input and history.'
    $caps = Invoke-WorkspaceRequest Get 'capabilities'
    if ($CheckModel) {
        if (-not $caps.features.modelTutor) { throw 'Configure the model on the backend first.' }
        $exercise = Invoke-WorkspaceRequest Post 'exercises' @{title='Echo'; language='java'; entryMode='JAVA_MAIN'
            rawStatement='Use Main.main(String[] args) to echo a single line from stdin unchanged to stdout.'}
        $path = "exercises/$($exercise.exerciseId)/extractions"
        $started = Invoke-WorkspaceRequest Post $path @{draftRevision=$exercise.draftRevision}
        $done = Wait-WorkspaceTask $started
        $state = Invoke-WorkspaceRequest Get "$($path)?draftRevision=$($exercise.draftRevision)"
        $result = Invoke-WorkspaceRequest Get "extractions/$($done.resultRef.id)"
        if ($state.latestExtractionId -ne $result.extractionId -or $result.status -ne 'READY' -or
            $result.proposedDefinition.constraintsConfirmed -ne $false -or
            $result.proposedDefinition.entrySpec.mode -ne 'JAVA_MAIN') { throw 'Unexpected extraction' }
        Write-Host "PASS extraction task $($done.taskId)"
        $conv = Invoke-WorkspaceRequest Post 'tutor/conversations' $context
        foreach ($level in 1..3) {
            $started = Invoke-WorkspaceRequest Post 'tutor/messages' @{conversationId=$conv.conversationId
                submissionId=$sid; text="Explain this program with a level $level hint. Do not run it."; hintLevel=$level}
            $done = Wait-WorkspaceTask $started
            $reply = Invoke-WorkspaceRequest Get "tutor/replies/$($done.resultRef.id)"
            if ($reply.deliveryMode -ne 'MODEL' -or $reply.submissionId -ne $sid -or
                $reply.content.hintLevel -ne $level -or $reply.content.evidenceRefs.Count -ne 0) {
                throw "Unexpected level $level reply or fallback for task $($done.taskId)"
            }
            Write-Host "PASS level $level task $($done.taskId)"
        }
    } elseif (-not $caps.features.modelTutor) {
        $conv = Invoke-WorkspaceRequest Post 'tutor/conversations' $context
        $task = Invoke-WorkspaceRequest Post 'tutor/messages' @{conversationId = $conv.conversationId
            submissionId = $sid; text = 'Explain the code'; hintLevel = 1}
        for ($i = 0; $i -lt 30; $i++) {
            $current = Invoke-WorkspaceRequest Get "tasks/$($task.taskId)"
            if ($current.finishedAt) { break }
            Start-Sleep -Milliseconds 150
        }
        if ($current.state -ne 'SUCCEEDED') { throw 'Offline task did not finish' }
        $reply = Invoke-WorkspaceRequest Get "tutor/replies/$($current.resultRef.id)"
        if ($reply.deliveryMode -ne 'FACT_FALLBACK' -or $reply.content.evidenceRefs.Count -ne 0) {
            throw 'Offline response must not invent evidence'
        }
        Write-Host 'PASS: offline tutor, task polling and empty evidence.'
    }
} finally {
    $null = Invoke-WorkspaceRequest Delete 'sessions/current'
}
