# 查看 echannel-agent 容器日志
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/docker-logs.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/docker-logs.ps1 -Service app -Tail 200
#   powershell -ExecutionPolicy Bypass -File scripts/docker-logs.ps1 -NoFollow
param(
    [string[]]$Service = @(),
    [int]$Tail = 100,
    [string]$EnvFile = '.env.docker',
    [switch]$NoFollow
)
. (Join-Path $PSScriptRoot 'docker-common.ps1')

$envPath = Ensure-DockerEnvFile -EnvFile $EnvFile
Assert-DockerReady
$Service = Resolve-DockerServiceList -Services $Service

$args = @('logs', '--tail', "$Tail")
if (-not $NoFollow) { $args += '-f' }
if ((Get-DockerArrayCount $Service) -gt 0) { $args += $Service }

Invoke-Compose -EnvFile $envPath @args
