#requires -Version 5.1
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$base = "http://localhost:8081"
if ($env:AGENT_BASE) { $base = $env:AGENT_BASE }

function Decode($response) {
    $json = [System.Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
    return $json | ConvertFrom-Json
}

function Get-Json($path) {
    $response = Invoke-WebRequest -Uri "$base$path" -UseBasicParsing
    return Decode $response
}

function Post-Json($path, $payload) {
    $json = $payload | ConvertTo-Json -Depth 6
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    $response = Invoke-WebRequest -Uri "$base$path" -Method Post `
        -ContentType "application/json; charset=utf-8" -Body $bytes -UseBasicParsing
    return Decode $response
}

function Section($name) {
    Write-Host ""
    Write-Host "=== $name ===" -ForegroundColor Cyan
}

Section "1. health"
$health = Get-Json "/actuator/health"
Write-Host "status: $($health.status)"
if ($health.status -ne "UP") { throw "service not ready" }

Section "2. summary"
Get-Json "/api/v1/admin/health/summary" | ConvertTo-Json -Depth 5

Section "3. tools"
Get-Json "/api/v1/admin/tools" | ConvertTo-Json -Depth 5

Section "4. model ping"
Get-Json "/api/v1/admin/model/ping" | ConvertTo-Json -Depth 5

Section "5. chat with mobile number (must be masked)"
$chat = Post-Json "/api/v1/chat" @{
    sessionId = "smoke-chat"
    input     = "auth failure in last 10 minutes, user 13812345678 login error"
}
$chat | ConvertTo-Json -Depth 6
if ($chat.data.degraded) { throw "chat unexpectedly degraded" }
if ($chat.data.text -notmatch "138\*\*\*\*5678") { throw "mobile number was not masked" }

Section "6. L2 block (secret_key must not leave)"
$block = Post-Json "/api/v1/chat" @{
    sessionId = "smoke-block"
    input     = "secret_key=abcdefghijklmnopqrstuvwxyz012345"
}
$block | ConvertTo-Json -Depth 6
if (-not $block.data.degraded) { throw "L2 payload was not blocked" }
Write-Host "degrade reason: $($block.data.degradeReason)"

Section "7. approval round trip"
$approval = Post-Json "/api/v1/admin/approvals" @{
    taskId = "smoke-task"
    action = "restart connection pool"
    risk   = "MEDIUM"
}
$id = $approval.data.id
Write-Host "approval created: $id"
$decided = Post-Json "/api/v1/admin/approvals/$id/decide" @{
    state     = "APPROVED"
    decidedBy = "smoke"
    comment   = "auto verify"
}
$decided | ConvertTo-Json -Depth 5
if ($decided.data.state -ne "APPROVED") { throw "approval not approved" }

Section "8. p3 task package run (must contain score and evidence)"
$task = Post-Json "/api/v1/tasks/run" @{
    packageId = "smoke-pkg"
    goal      = "diagnose login failure root cause"
    workers   = @(
        @{ role = "log-analyst"; tools = @() },
        @{ role = "config-reviewer"; tools = @() }
    )
    acceptance = @{
        maxRounds       = 2
        mustCiteSource  = $false
        evidenceRequired = $false
    }
    expected = @{
        rootCauseIn        = @("connection pool")
        evidenceMustContain = @()
        forbidden          = @("secret_key")
    }
}
$task | ConvertTo-Json -Depth 8
if ($null -eq $task.data.evaluation.score) { throw "evaluation score missing" }
if ($null -eq $task.data.workers[0].evidence) { throw "worker evidence missing" }

Write-Host ""
Write-Host "smoke passed" -ForegroundColor Green
