# 构建 echannel-agent 镜像（全部或指定服务）
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/docker-build.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/docker-build.ps1 -Service runtime,web
#   powershell -ExecutionPolicy Bypass -File scripts/docker-build.ps1 -Tag 1.0.0
param(
    [string[]]$Service = @(),
    [string]$Tag = 'dev',
    [string]$EnvFile = '.env.docker',
    [switch]$Sandbox,
    [switch]$NoCache
)
. (Join-Path $PSScriptRoot 'docker-common.ps1')

$envPath = Ensure-DockerEnvFile -EnvFile $EnvFile
Assert-DockerReady
$Service = Resolve-DockerServiceList -Services $Service

$args = @('build')
if ($Tag) { $env:IMAGE_TAG = $Tag }
if ($NoCache) { $args += '--no-cache' }
if ((Get-DockerArrayCount $Service) -gt 0) { $args += $Service }

Write-Host "[docker] 构建：docker compose $($args -join ' ')" -ForegroundColor Cyan
Invoke-Compose -EnvFile $envPath -Sandbox:$Sandbox @args
Write-Host '[docker] 构建完成。' -ForegroundColor Green
