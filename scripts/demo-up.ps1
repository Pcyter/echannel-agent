# 内网演示一键启停（Windows PowerShell 5.1+）
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1                  # 五进程：网关 8080 + app 8081 + runtime 8082 + rdmp 8084 + graph 8085
#   powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -WithWeb         # 另起前端 dev server 5173（需先 npm install）
#   powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -WithWeb -Agui   # 前端切到 AG-UI 事件流（VITE_AGUI_ENABLED=true）
#   powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Embedded        # 回滚：仅起三进程，app 内嵌运行时走同步 /chat
#   powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Profile newland # 走内部模型（需 NEWLAND_AUTH_TOKEN）
#   powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -SkipBuild       # 跳过 mvn package
#   powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Stop            # 停止本次启动的进程
#
# 说明：
#   - rdmp 依赖本地 MySQL（默认 rdmpdb，可用 RDMP_DB_* 覆盖）；MySQL 不可用时 rdmp 进程仍能起，但接口会报错。
#   - 演示默认 local（Mock 模型 + 内存会话），不依赖任何外部模型服务。
#   - pid 与日志写入 logs/（已在 .gitignore 中）。

param(
    [ValidateSet('local', 'newland', 'agnes')]
    [string]$Profile = 'local',
    [switch]$WithWeb,
    [switch]$Agui,
    [switch]$Embedded,
    [switch]$SkipBuild,
    [switch]$Stop
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$LogDir = Join-Path $Root 'logs'
$PidFile = Join-Path $LogDir 'demo-pids.json'

if (-not (Test-Path -LiteralPath $LogDir)) {
    New-Item -ItemType Directory -Path $LogDir | Out-Null
}

function Write-Step($text) { Write-Host "[demo] $text" -ForegroundColor Cyan }

# 加载根目录 .env.local（KEY=VALUE），写入当前进程环境，供 Start-Process 起的 java 继承
# 覆盖 REDIS_PASSWORD、NEWLAND_BASE_URL 等由 ${VAR:} 占位的配置；已存在的环境变量以文件为准
# 必须显式按 UTF-8 读取：Windows PowerShell 5.1 的 Get-Content 默认走 ANSI，
# 无 BOM 的 UTF-8 中文注释会被误解码并吞掉其后的键值行（实测 REDIS_PASSWORD 因此丢失）
function Import-DotEnv([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return @() }
    $loaded = @()
    foreach ($line in [IO.File]::ReadAllLines($Path, [Text.Encoding]::UTF8)) {
        $trim = $line.Trim().TrimStart([char]0xFEFF)
        if ($trim -eq '' -or $trim.StartsWith('#')) { continue }
        if ($trim -match '^(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$') {
            $key = $matches[1]
            $val = $matches[2].Trim()
            if ($val.Length -ge 2) {
                if (($val.StartsWith('"') -and $val.EndsWith('"')) -or ($val.StartsWith("'") -and $val.EndsWith("'"))) {
                    $val = $val.Substring(1, $val.Length - 2)
                }
            }
            Set-Item -Path "Env:$key" -Value $val
            $loaded += $key
        }
    }
    return $loaded
}

function Read-PidMap {
    if (Test-Path -LiteralPath $PidFile) {
        try {
            $raw = Get-Content -LiteralPath $PidFile -Raw
            $obj = $raw | ConvertFrom-Json
            $map = @{}
            foreach ($p in $obj.PSObject.Properties) { $map[$p.Name] = [int]$p.Value }
            return $map
        } catch {
            Write-Host "[demo] pid 文件损坏，忽略：$PidFile" -ForegroundColor Yellow
            return @{}
        }
    }
    return @{}
}

function Save-PidMap($map) {
    $map | ConvertTo-Json | Set-Content -LiteralPath $PidFile -Encoding UTF8
}

function Stop-Demo {
    $map = Read-PidMap
    if ($map.Count -eq 0) {
        Write-Host "[demo] 未发现本脚本启动的进程（$PidFile 不存在）" -ForegroundColor Yellow
        return
    }
    foreach ($name in $map.Keys) {
        $procId = $map[$name]
        $proc = Get-Process -Id $procId -ErrorAction SilentlyContinue
        if ($proc) {
            Write-Step "停止 $name (pid=$procId)"
            # 结束进程树：前端 dev server 会派生 node 子进程
            & taskkill /PID $procId /T /F 2>$null | Out-Null
        } else {
            Write-Step "$name (pid=$procId) 已不在运行"
        }
    }
    Remove-Item -LiteralPath $PidFile -Force
    Write-Host "[demo] 已停止" -ForegroundColor Green
}

function Test-Port([string]$TargetHost, [int]$Port, [int]$TimeoutMs = 800) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $task = $client.ConnectAsync($TargetHost, $Port)
        if ($task.Wait($TimeoutMs) -and $client.Connected) { return $true }
        return $false
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Wait-Port([string]$Name, [string]$TargetHost, [int]$Port, [int]$TimeoutSec = 90) {
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        if (Test-Port -TargetHost $TargetHost -Port $Port) {
            Write-Step "$Name 端口 $Port 就绪"
            return $true
        }
        Start-Sleep -Milliseconds 800
    }
    Write-Host "[demo] $Name 未在 ${TimeoutSec}s 内监听 $Port" -ForegroundColor Red
    return $false
}

function Assert-NotOccupied([string]$Name, [int]$Port) {
    if (Test-Port -TargetHost '127.0.0.1' -Port $Port) {
        throw "$Name 端口 $Port 已被占用，请先停止旧进程（或改用 demo-down 清理）"
    }
}

function Start-JavaService([string]$Name, [string]$Jar, [string]$WindowStyle = 'Hidden', [string]$ExtraArgs = '') {
    $outLog = Join-Path $LogDir "demo-$Name.log"
    $errLog = Join-Path $LogDir "demo-$Name.err.log"
    # 用单个参数字符串，确保安装路径含空格时也能正确传给 JVM
    $argString = '-jar "' + $Jar + '" --spring.profiles.active=' + $Profile
    if ($ExtraArgs) { $argString += ' ' + $ExtraArgs }
    Write-Step "启动 $Name（profile=$Profile）→ $outLog"
    $proc = Start-Process -FilePath $javaExe -ArgumentList $argString -WorkingDirectory $Root `
        -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
        -WindowStyle $WindowStyle -PassThru
    return $proc
}

function Show-LogTail([string]$Name, [int]$Lines = 25) {
    $path = Join-Path $LogDir "demo-$Name.log"
    if (Test-Path -LiteralPath $path) {
        Write-Host "--- $path (tail $Lines) ---" -ForegroundColor DarkGray
        Get-Content -LiteralPath $path -Tail $Lines
    }
    $errPath = Join-Path $LogDir "demo-$Name.err.log"
    if ((Test-Path -LiteralPath $errPath) -and ((Get-Item -LiteralPath $errPath).Length -gt 0)) {
        Write-Host "--- $errPath (tail $Lines) ---" -ForegroundColor DarkGray
        Get-Content -LiteralPath $errPath -Tail $Lines
    }
}

if ($Stop) {
    Stop-Demo
    exit 0
}

# ---------- 前置检查 ----------
$envFile = Join-Path $Root '.env.local'
$loadedKeys = Import-DotEnv $envFile
if ($loadedKeys.Count -gt 0) {
    Write-Step ('已加载 .env.local：' + ($loadedKeys -join ', '))
} else {
    Write-Host "[demo] 未找到 .env.local，REDIS_PASSWORD / NEWLAND_BASE_URL 等将为空" -ForegroundColor Yellow
}

# P6-2：config/datasource.yml 已不再带口令默认值（缺失时连库必失败），改由启动器为本地演示兜底。
# 只作用于本脚本拉起的进程，不会随配置产物进入联调/生产；真实口令请写进 .env.local（已 gitignore）。
if (-not $env:RDMP_DB_PASSWORD) {
    $env:RDMP_DB_PASSWORD = '123456'
    Write-Host "[demo] 未配置 RDMP_DB_PASSWORD，本次用本地开发缺省值；联调/生产请在 .env.local 显式设置" -ForegroundColor Yellow
}

# java 解析：优先 PATH，其次 JAVA_HOME（本机 PATH 常缺 java，只有 JAVA_HOME）
$javaExe = $null
$javaCmd = Get-Command java -ErrorAction SilentlyContinue
if ($javaCmd) {
    $javaExe = $javaCmd.Source
} elseif ($env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\java.exe'
    if (Test-Path -LiteralPath $candidate) { $javaExe = $candidate }
}
if (-not $javaExe) { throw '未找到 java：PATH 与 JAVA_HOME 均无可用 java.exe（需 JDK 21）' }
# 不用 java -version 探测：它写 stderr，在 $ErrorActionPreference='Stop' 下会被当成异常
Write-Step ('java: ' + $javaExe)
Write-Step "仓库根：$Root"

$appJar = Join-Path $Root 'echannel-agent-app/target/echannel-agent.jar'
$rdmpJar = Join-Path $Root 'echannel-agent-rdmp/target/echannel-agent-rdmp.jar'
$gatewayJar = Join-Path $Root 'echannel-agent-gateway/target/echannel-agent-gateway.jar'
$runtimeJar = Join-Path $Root 'echannel-agent-runtime/target/echannel-agent-runtime-exec.jar'
$graphJar = Join-Path $Root 'echannel-agent-graph/target/echannel-agent-graph.jar'

$allJars = @($gatewayJar, $appJar, $rdmpJar)
if (-not $Embedded) { $allJars += @($runtimeJar, $graphJar) }
$needBuild = $allJars | Where-Object { -not (Test-Path -LiteralPath $_) }

if ($needBuild -and -not $SkipBuild) {
    Write-Step '缺少 jar，执行 mvn -q -DskipTests package …'
    Push-Location $Root
    try {
        & mvn -q -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw "mvn package 失败（exit=$LASTEXITCODE）" }
    } finally {
        Pop-Location
    }
}
foreach ($jar in $allJars) {
    if (-not (Test-Path -LiteralPath $jar)) { throw "缺少 jar：$jar（先执行 mvn -DskipTests package）" }
}

Assert-NotOccupied 'gateway' 8080
Assert-NotOccupied 'app' 8081
Assert-NotOccupied 'rdmp' 8084
if (-not $Embedded) {
    Assert-NotOccupied 'runtime' 8082
    Assert-NotOccupied 'graph' 8085
}

# ---------- 启动 ----------
$map = @{}
$failed = @()

$gateway = Start-JavaService -Name 'gateway' -Jar $gatewayJar
$map['gateway'] = $gateway.Id

# 五进程模式：app 通过 A2A 调用独立运行时；-Embedded 回滚为内嵌运行时 + 同步 /chat
$appExtra = if ($Embedded) { '' } else { '--agent.runtime.mode=a2a' }
$app = Start-JavaService -Name 'app' -Jar $appJar -ExtraArgs $appExtra
$map['app'] = $app.Id

$rdmp = Start-JavaService -Name 'rdmp' -Jar $rdmpJar
$map['rdmp'] = $rdmp.Id

if (-not $Embedded) {
    $runtime = Start-JavaService -Name 'runtime' -Jar $runtimeJar
    $map['runtime'] = $runtime.Id

    $graph = Start-JavaService -Name 'graph' -Jar $graphJar
    $map['graph'] = $graph.Id
}

Save-PidMap $map

if (-not (Wait-Port -Name 'gateway' -TargetHost '127.0.0.1' -Port 8080 -TimeoutSec 120)) { $failed += 'gateway' }
if (-not (Wait-Port -Name 'app' -TargetHost '127.0.0.1' -Port 8081 -TimeoutSec 120)) { $failed += 'app' }
if (-not (Wait-Port -Name 'rdmp' -TargetHost '127.0.0.1' -Port 8084 -TimeoutSec 120)) { $failed += 'rdmp' }
if (-not $Embedded) {
    if (-not (Wait-Port -Name 'runtime' -TargetHost '127.0.0.1' -Port 8082 -TimeoutSec 120)) { $failed += 'runtime' }
    if (-not (Wait-Port -Name 'graph' -TargetHost '127.0.0.1' -Port 8085 -TimeoutSec 120)) { $failed += 'graph' }
}

if ($WithWeb) {
    $webDir = Join-Path $Root 'echannel-agent-web'
    if (-not (Test-Path -LiteralPath (Join-Path $webDir 'node_modules'))) {
        Write-Host '[demo] 前端未安装依赖：请先 cd echannel-agent-web && npm install（本次跳过前端）' -ForegroundColor Yellow
    } elseif (Test-Port -TargetHost '127.0.0.1' -Port 5173) {
        Write-Host '[demo] 5173 已被占用，跳过前端 dev server' -ForegroundColor Yellow
    } else {
        $webOut = Join-Path $LogDir 'demo-web.log'
        $webErr = Join-Path $LogDir 'demo-web.err.log'
        $env:VITE_AGUI_ENABLED = if ($Agui -and -not $Embedded) { 'true' } else { 'false' }
        Write-Step "启动前端 dev server（AG-UI=$env:VITE_AGUI_ENABLED）→ $webOut"
        $npm = Get-Command npm.cmd -ErrorAction SilentlyContinue
        if (-not $npm) { $npm = Get-Command npm -ErrorAction SilentlyContinue }
        if (-not $npm) {
            Write-Host '[demo] 未找到 npm，跳过前端' -ForegroundColor Yellow
        } else {
            $web = Start-Process -FilePath $npm.Source -ArgumentList @('run', 'dev') -WorkingDirectory $webDir `
                -RedirectStandardOutput $webOut -RedirectStandardError $webErr -WindowStyle Hidden -PassThru
            $map['web'] = $web.Id
            Save-PidMap $map
            if (-not (Wait-Port -Name 'web' -TargetHost '127.0.0.1' -Port 5173 -TimeoutSec 90)) { $failed += 'web' }
        }
    }
}

# ---------- 汇总 ----------
Write-Host ''
Write-Host '================ 内网演示已启动 ================' -ForegroundColor Green
Write-Host '  前端控制台   http://localhost:5173   （-WithWeb 时可用；默认同步 /chat，-Agui 切 AG-UI）'
Write-Host '  网关         http://localhost:8080/actuator/health'
Write-Host '  Agent 对话   http://localhost:8081/actuator/health'
Write-Host '  需求平台     http://localhost:8084/actuator/health'
if (-not $Embedded) {
    Write-Host '  问答运行时   http://localhost:8082/actuator/health  （A2A: /.well-known/agent-card.json，AG-UI: POST /agui）'
    Write-Host '  工作流服务   http://localhost:8085/actuator/health  （A2A: /.well-known/agent-card.json）'
}
Write-Host '  日志目录     logs/demo-*.log'
Write-Host '  停止命令     powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Stop'
Write-Host '  回滚开关     -Embedded 退回三进程与同步 /chat'
Write-Host '================================================' -ForegroundColor Green

if ($failed.Count -gt 0) {
    Write-Host ''
    Write-Host ("[demo] 以下服务未就绪：" + ($failed -join ', ')) -ForegroundColor Red
    foreach ($name in $failed) { Show-LogTail -Name $name }
    exit 1
}

Write-Host ''
Write-Host '提示：' -ForegroundColor Cyan
Write-Host '  1) 首次演示前先建库：mysql -uroot -p < scripts/mysql/01_schema.sql，再依次执行 02_dict_init.sql、03_dict_item_version.sql、04_requirement_project_id_nullable.sql'
Write-Host '  2) rdmp 接口报错时先查 MySQL：默认库 rdmpdb，可用 RDMP_DB_URL/RDMP_DB_USER/RDMP_DB_PASSWORD 覆盖'
Write-Host '  3) 演示身份用请求头 X-User-Id（无鉴权，仅限内网；审批人校验是防误操作的软约束）'
Write-Host '  4) 需要真实模型时：$env:NEWLAND_AUTH_TOKEN=... 后重跑 -Profile newland'
