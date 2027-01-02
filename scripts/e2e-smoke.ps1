#requires -Version 5.1
param([switch]$ProfileOnly)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$baseUrl = "http://localhost:8081"
if ($env:AGENT_BASE) { $baseUrl = $env:AGENT_BASE }

function Decode($response) {
    $json = [System.Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
    return $json | ConvertFrom-Json
}

function Get-Json($path) {
    $response = Invoke-WebRequest -Uri "$baseUrl$path" -UseBasicParsing
    return Decode $response
}

function Post-Json($path, $payload, $headers = @{}) {
    $json = $payload | ConvertTo-Json -Depth 6
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    $response = Invoke-WebRequest -Uri "$baseUrl$path" -Method Post `
        -ContentType "application/json; charset=utf-8" -Body $bytes `
        -Headers $headers -UseBasicParsing
    return Decode $response
}

function Profile-Call($method, $path) {
    $response = Invoke-WebRequest -Uri "$baseUrl$path" -Method $method `
        -Headers @{ "X-User-Id" = "smoke-profile-user" } -UseBasicParsing
    return Decode $response
}

function Section($name) {
    Write-Host ""
    Write-Host "=== $name ===" -ForegroundColor Cyan
}

function Invoke-ProfileMemorySmoke {
    Section "user profile memory across sessions"
    $profileHeaders = @{ "X-User-Id" = "smoke-profile-user" }
    $suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $saveProfile = Post-Json "/api/v1/chat" @{
        sessionId = "smoke-profile-s1-$suffix"
        input     = "记住我的职业是需求分析师"
    } $profileHeaders
    if ($saveProfile.code -ne 0) { throw "profile save failed: $($saveProfile.message)" }
    if ($saveProfile.data.memoryChanges.Count -lt 1 -or $saveProfile.data.memoryChanges[0].field -ne "occupation") {
        throw "profile save response missing occupation memoryChange"
    }

    $profileSnapshot = Profile-Call "GET" "/api/v1/profile/memory"
    if ($profileSnapshot.code -ne 0) { throw "profile snapshot failed: $($profileSnapshot.message)" }
    if (-not $profileSnapshot.data.enabled -or $profileSnapshot.data.anonymous) {
        throw "profile snapshot should be enabled for X-User-Id"
    }
    if ($profileSnapshot.data.facts.Count -ne 1 -or $profileSnapshot.data.facts[0].value -ne "需求分析师") {
        throw "profile snapshot did not contain saved occupation"
    }

    $newSession = Post-Json "/api/v1/chat" @{
        sessionId = "smoke-profile-s2-$suffix"
        input     = "你都记得我什么"
    } $profileHeaders
    if ($newSession.code -ne 0) { throw "profile query failed: $($newSession.message)" }
    if ($newSession.data.text -notmatch "需求分析师") {
        throw "new session did not use cross-session profile"
    }

    $deleteProfile = Profile-Call "DELETE" "/api/v1/profile/memory/occupation"
    if ($deleteProfile.code -ne 0 -or $deleteProfile.data.facts.Count -ne 0) {
        throw "profile field deletion did not return empty snapshot"
    }
    $clearProfile = Profile-Call "DELETE" "/api/v1/profile/memory?all=true"
    if ($clearProfile.code -ne 0 -or $clearProfile.data.facts.Count -ne 0) {
        throw "profile clear did not return empty snapshot"
    }
}

if ($ProfileOnly) {
    Invoke-ProfileMemorySmoke
    Write-Host "profile smoke passed" -ForegroundColor Green
    return
}

Section "1. health"
$health = Get-Json "/actuator/health"
Write-Host "status: $($health.status)"
if ($health.status -ne "UP") { throw "service not ready" }

Section "2. summary"
Get-Json "/api/v1/admin/health/summary" | ConvertTo-Json -Depth 5

Section "3. tools"
Get-Json "/api/v1/admin/tools" | ConvertTo-Json -Depth 5

Invoke-ProfileMemorySmoke

Section "5. chat with mobile number (must be masked)"
$chat = Post-Json "/api/v1/chat" @{
    sessionId = "smoke-chat"
    input     = "auth failure in last 10 minutes, user 13812345678 login error"
}
$chat | ConvertTo-Json -Depth 6
if ($chat.data.degraded) {
    $reason = [string]$chat.data.degradeReason
    # 5.3：沙箱后端不可达时输出可读中文降级说明与追踪号，不把整段冒烟判为失败
    if ($reason -match "执行环境|沙箱" -or $chat.data.text -match "执行环境暂不可用") {
        Write-Host "sandbox unavailable, degraded honestly: $reason" -ForegroundColor Yellow
        Write-Host $chat.data.text
    } elseif ($reason -match "需要授权" -or $chat.data.text -match "需要先授权") {
        Write-Host "write authorization required: $reason" -ForegroundColor Yellow
    } else {
        throw "chat unexpectedly degraded: $reason"
    }
} elseif ($chat.data.text -notmatch "138\*\*\*\*5678") {
    throw "mobile number was not masked"
}

Section "6. L2 block (secret_key must not leave)"
$block = Post-Json "/api/v1/chat" @{
    sessionId = "smoke-block"
    input     = "secret_key=abcdefghijklmnopqrstuvwxyz012345"
}
$block | ConvertTo-Json -Depth 6
$blockReason = [string]$block.data.degradeReason
if ($blockReason -match "执行环境|沙箱" -or $block.data.text -match "执行环境暂不可用") {
    Write-Host "sandbox unavailable, L2 assertion skipped (honest degradation)" -ForegroundColor Yellow
} else {
    if (-not $block.data.degraded) { throw "L2 payload was not blocked" }
    Write-Host "degrade reason: $blockReason"
}

Section "7. task package entry retired (expect 404)"
$payload = @{
    packageId = "smoke-pkg"
    goal      = "diagnose login failure root cause"
    workers   = @(@{ role = "log-analyst"; tools = @() })
} | ConvertTo-Json -Depth 5
$status = 0
$body = $null
try {
    $response = Invoke-WebRequest -Uri "$baseUrl/api/v1/tasks/run" -Method Post `
        -ContentType "application/json; charset=utf-8" `
        -Body ([System.Text.Encoding]::UTF8.GetBytes($payload)) -UseBasicParsing
    $status = [int]$response.StatusCode
    $body = Decode $response
} catch {
    $webResponse = $_.Exception.Response
    if ($webResponse) { $status = [int]$webResponse.StatusCode }
    if ($_.ErrorDetails.Message) {
        $body = $_.ErrorDetails.Message | ConvertFrom-Json
    } elseif ($webResponse -and $webResponse.GetResponseStream) {
        $reader = New-Object System.IO.StreamReader($webResponse.GetResponseStream(), [System.Text.Encoding]::UTF8)
        $raw = $reader.ReadToEnd()
        if ($raw) { $body = $raw | ConvertFrom-Json }
    }
}
if ($status -ne 404) { throw "retired task endpoint returned $status, expected 404" }
if ($body -and $null -ne $body.code -and $body.code -ne 404) {
    throw "retired task endpoint returned code=$($body.code), expected 404"
}
Write-Host "task endpoint retired: HTTP $status code=$($body.code)"

Write-Host ""
Write-Host "smoke passed" -ForegroundColor Green
