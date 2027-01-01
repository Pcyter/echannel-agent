# 启动 echannel-agent 全量 Docker 栈（默认八服务）
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/docker-up.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/docker-up.ps1 -Service gateway,app,runtime,rdmp,graph
#   powershell -ExecutionPolicy Bypass -File scripts/docker-up.ps1 -NoBuild
#   powershell -ExecutionPolicy Bypass -File scripts/docker-up.ps1 -Sandbox
param(
    [string[]]$Service = @(),
    [string]$EnvFile = '.env.docker',
    [switch]$NoBuild,
    [switch]$Sandbox,
    [int]$TimeoutSeconds = 240
)
. (Join-Path $PSScriptRoot 'docker-common.ps1')

$envPath = Ensure-DockerEnvFile -EnvFile $EnvFile
Assert-DockerReady
$Service = Resolve-DockerServiceList -Services $Service

$upArgs = @('up', '-d')
if (-not $NoBuild) { $upArgs += '--build' }
if ((Get-DockerArrayCount $Service) -gt 0) { $upArgs += $Service }

Write-Host "[docker] 启动：docker compose $($upArgs -join ' ')" -ForegroundColor Cyan
Invoke-Compose -EnvFile $envPath -Sandbox:$Sandbox @upArgs

$waitServices = @()
if ((Get-DockerArrayCount $Service) -gt 0) { $waitServices = $Service }
Wait-ComposeHealthy -EnvFile $envPath -Services $waitServices -TimeoutSeconds $TimeoutSeconds
Show-AccessUrls -EnvFile $envPath
