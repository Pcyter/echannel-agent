# 查看 echannel-agent 容器状态
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/docker-ps.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/docker-ps.ps1 -Service app
param(
    [string[]]$Service = @(),
    [string]$EnvFile = '.env.docker'
)
. (Join-Path $PSScriptRoot 'docker-common.ps1')

$envPath = Ensure-DockerEnvFile -EnvFile $EnvFile
Assert-DockerReady
$Service = Resolve-DockerServiceList -Services $Service

$args = @('ps')
if ((Get-DockerArrayCount $Service) -gt 0) { $args += $Service }
Invoke-Compose -EnvFile $envPath @args
