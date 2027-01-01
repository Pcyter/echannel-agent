# 停止 echannel-agent Docker 栈
# 默认保留全部数据卷；只有显式 -Volumes 才清理卷（含 MySQL/Redis 数据，不可逆）。
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/docker-down.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/docker-down.ps1 -Volumes
param(
    [string]$EnvFile = '.env.docker',
    [switch]$Volumes,
    [switch]$RemoveImages,
    [switch]$Sandbox,
    [switch]$Yes,
    [switch]$DryRun,
    [switch]$Help
)
. (Join-Path $PSScriptRoot 'docker-common.ps1')

if ($Help) {
    @'
用法：
  scripts/docker-down.ps1 [-EnvFile .env.docker] [-Sandbox] [-DryRun]
  scripts/docker-down.ps1 -Volumes [-Yes] [-RemoveImages]

选项：
  -Volumes      停止并删除命名卷（含 MySQL/Redis 数据，不可逆）
  -Yes          跳过删卷确认
  -RemoveImages 同时删除 compose 服务镜像
  -Sandbox      合并 docker-compose.sandbox.yml
  -DryRun       只打印将执行的 docker compose 命令，不实际停止
  -Help         显示本帮助
'@ | Write-Host
    exit 0
}

$envPath = Ensure-DockerEnvFile -EnvFile $EnvFile
Assert-DockerReady

if ($DryRun) {
    $dryArgs = @('down')
    if ($Volumes) { $dryArgs += '-v' }
    if ($RemoveImages) { $dryArgs += @('--rmi', 'local') }
    $base = Get-ComposeBaseArgs -EnvFile $envPath -Sandbox:$Sandbox
    Write-Host "[dry-run] docker $($base -join ' ') $($dryArgs -join ' ')"
    exit 0
}

$args = @('down')
if ($Volumes) {
    if (-not $Yes) {
        $answer = Read-Host '将删除全部 compose 数据卷（含 MySQL/Redis 数据），不可恢复。输入 yes 继续'
        if ($answer -ne 'yes') {
            Write-Host '[docker] 已取消，未执行清理。' -ForegroundColor Yellow
            exit 1
        }
    }
    $args += '-v'
}
if ($RemoveImages) { $args += @('--rmi', 'local') }

Write-Host "[docker] 停止：docker compose $($args -join ' ')" -ForegroundColor Cyan
Invoke-Compose -EnvFile $envPath -Sandbox:$Sandbox @args
if (-not $Volumes) {
    Write-Host '[docker] 容器已停止，数据卷保留。' -ForegroundColor Green
} else {
    Write-Host '[docker] 容器与数据卷已删除。' -ForegroundColor Yellow
}
