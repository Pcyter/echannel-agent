# echannel-agent Docker 脚本公共函数（PowerShell 5.1+）
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

try {
    [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
    $OutputEncoding = [System.Text.UTF8Encoding]::new($false)
} catch { }

function Resolve-DockerServiceList {
    param([object[]]$Services)
    if (-not $Services -or (Get-DockerArrayCount $Services) -eq 0) { return @() }
    return @(
        $Services |
            ForEach-Object { "$_".Split(',') } |
            ForEach-Object { $_.Trim() } |
            Where-Object { $_ }
    )
}

function Get-DockerArrayCount {
    param($InputObject)
    if ($null -eq $InputObject) { return 0 }
    return @($InputObject).Count
}

function Get-DockerRoot {
    return Split-Path -Parent $PSScriptRoot
}

function Resolve-DockerEnvFile {
    param([string]$EnvFile)
    $root = Get-DockerRoot
    if (-not $EnvFile) { $EnvFile = Join-Path $root '.env.docker' }
    if (-not [IO.Path]::IsPathRooted($EnvFile)) { $EnvFile = Join-Path $root $EnvFile }
    return [IO.Path]::GetFullPath($EnvFile)
}

function Assert-DockerReady {
    docker info --format '{{.ServerVersion}}' *> $null
    if ($LASTEXITCODE -ne 0) {
        throw 'Docker daemon 不可用：请先启动 Docker Desktop/Engine 后重试。'
    }
    docker compose version *> $null
    if ($LASTEXITCODE -ne 0) {
        throw '未找到 docker compose v2 插件。'
    }
}

function Ensure-DockerEnvFile {
    param([string]$EnvFile)
    $path = Resolve-DockerEnvFile -EnvFile $EnvFile
    if (-not (Test-Path -LiteralPath $path)) {
        $example = Join-Path (Get-DockerRoot) '.env.docker.example'
        Copy-Item -LiteralPath $example -Destination $path
        Write-Host "[docker] 已从样例创建 $path；默认仅适合本地演示，请按需修改密码/密钥。" -ForegroundColor Yellow
    }
    return $path
}

function Get-ComposeBaseArgs {
    param([string]$EnvFile, [switch]$Sandbox)
    $root = Get-DockerRoot
    $args = @('compose', '--project-directory', $root, '-f', (Join-Path $root 'docker-compose.yml'), '--env-file', $EnvFile)
    if ($Sandbox) {
        $args += @('-f', (Join-Path $root 'docker-compose.sandbox.yml'))
    }
    return ,$args
}

function Invoke-Compose {
    param([string]$EnvFile, [switch]$Sandbox, [Parameter(ValueFromRemainingArguments = $true)][string[]]$ComposeArgs)
    $base = Get-ComposeBaseArgs -EnvFile $EnvFile -Sandbox:$Sandbox
    Push-Location (Get-DockerRoot)
    try {
        & docker @base @ComposeArgs
        if ($LASTEXITCODE -ne 0) { throw "docker compose 失败（exit=$LASTEXITCODE）" }
    } finally {
        Pop-Location
    }
}

function Wait-ComposeHealthy {
    param([string]$EnvFile, [string[]]$Services, [int]$TimeoutSeconds = 240)
    if (-not $Services -or (Get-DockerArrayCount $Services) -eq 0) {
        $base = Get-ComposeBaseArgs -EnvFile $EnvFile
        $Services = @(& docker @base config --services | Where-Object { $_ })
        if ($LASTEXITCODE -ne 0 -or (Get-DockerArrayCount $Services) -eq 0) {
            throw '无法从 compose 解析待等待服务列表。'
        }
    }
    $wanted = @($Services | Where-Object { $_ })
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $wantedCount = Get-DockerArrayCount $wanted
    Write-Host "[docker] 等待 $wantedCount 个目标服务健康检查..." -ForegroundColor Cyan
    while ((Get-Date) -lt $deadline) {
        $raw = docker compose --project-directory (Get-DockerRoot) -f (Join-Path (Get-DockerRoot) 'docker-compose.yml') --env-file $EnvFile ps --format json 2>$null
        if ($LASTEXITCODE -ne 0) { Start-Sleep -Seconds 3; continue }
        $rows = @()
        foreach ($line in ($raw -split "`n")) {
            $trim = $line.Trim()
            if (-not $trim) { continue }
            try { $rows += ($trim | ConvertFrom-Json) } catch { }
        }
        $matched = @($rows | Where-Object { $wanted -contains $_.Service })
        $matchedCount = Get-DockerArrayCount $matched
        if ($matchedCount -gt 0 -and $matchedCount -eq $wantedCount) {
            $notReady = @($matched | Where-Object {
                $_.Health -and $_.Health -notin @('healthy', 'None', '')
            })
            if ((Get-DockerArrayCount $notReady) -eq 0) {
                Write-Host "[docker] 目标服务健康检查通过（$matchedCount 个服务）。" -ForegroundColor Green
                return
            }
        }
        Start-Sleep -Seconds 4
    }
    docker compose --project-directory (Get-DockerRoot) -f (Join-Path (Get-DockerRoot) 'docker-compose.yml') --env-file $EnvFile ps
    throw "等待服务健康超时（${TimeoutSeconds}s）；请查看上方状态与 docker logs。"
}

function Show-AccessUrls {
    param([string]$EnvFile)
    $web = '8088'; $gw = '8080'; $my = '13306'; $rd = '16379'
    if (Test-Path -LiteralPath $EnvFile) {
        foreach ($line in [IO.File]::ReadAllLines($EnvFile)) {
            if ($line -match '^\s*WEB_HTTP_PORT\s*=\s*(.+)$') { $web = $Matches[1].Trim() }
            if ($line -match '^\s*GATEWAY_HOST_PORT\s*=\s*(.+)$') { $gw = $Matches[1].Trim() }
            if ($line -match '^\s*MYSQL_HOST_PORT\s*=\s*(.+)$') { $my = $Matches[1].Trim() }
            if ($line -match '^\s*REDIS_HOST_PORT\s*=\s*(.+)$') { $rd = $Matches[1].Trim() }
        }
    }
    Write-Host ''
    Write-Host '访问入口：' -ForegroundColor Cyan
    Write-Host "  前端控制台  http://localhost:$web"
    Write-Host "  网关健康    http://localhost:$gw/actuator/health"
    Write-Host "  MySQL       127.0.0.1:$my（容器内 mysql:3306）"
    Write-Host "  Redis       127.0.0.1:$rd（容器内 redis:6379）"
}
