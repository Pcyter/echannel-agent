# 一键启动/验收 pyagent（Windows PowerShell）
# 用法：
#   powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1 -ResetDb
#   powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1 -Mode real|both
#   powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1 -NoEval
param(
  [ValidateSet("mock", "real", "both")]
  [string]$Mode = "mock",
  [switch]$ResetDb,
  [switch]$NoEval,
  [string]$RealProvider = "newland"
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
Push-Location $Root
try {
  $Py = $env:PYTHON_BIN
  if (-not $Py) {
    if (Test-Path ".venv\Scripts\python.exe") { $Py = ".venv\Scripts\python.exe" }
    elseif (Get-Command python -ErrorAction SilentlyContinue) { $Py = "python" }
    else { throw "未找到 Python 3.12+，请先运行 uv sync 或设置 PYTHON_BIN" }
  }
  & $Py -c "import sys; assert sys.version_info >= (3, 12), sys.version.split()[0]"
  if ($LASTEXITCODE -ne 0) { throw "需要 Python 3.12+" }

  New-Item -ItemType Directory -Force -Path reports, data | Out-Null

  $initArgs = @("scripts/init_rdmp_db.py")
  if ($ResetDb) { $initArgs += "--reset" }
  & $Py @initArgs
  if ($LASTEXITCODE -ne 0) { throw "数据库初始化失败" }

  function Stop-PyAgent {
    if ($script:ServerProcess -and -not $script:ServerProcess.HasExited) {
      Stop-Process -Id $script:ServerProcess.Id -Force -ErrorAction SilentlyContinue
    }
    if (Test-Path "reports\pyagent-server.pid") { Remove-Item -Force "reports\pyagent-server.pid" -ErrorAction SilentlyContinue }
  }

  function Start-PyAgent([string]$Provider) {
    Stop-PyAgent
    Write-Host "[run-pyagent] 启动 pyagent（MODEL_PROVIDER=$Provider，9080/9081）..."
    $env:MODEL_PROVIDER = $Provider
    $script:ServerProcess = Start-Process -FilePath $Py -ArgumentList "-m", "pyagent.main" -PassThru -NoNewWindow `
      -RedirectStandardOutput "reports\pyagent-server.log" -RedirectStandardError "reports\pyagent-server.err.log"
    $script:ServerProcess.Id | Set-Content "reports\pyagent-server.pid"
    for ($i = 0; $i -lt 120; $i++) {
      try {
        $up1 = (Invoke-RestMethod -Uri "http://127.0.0.1:9080/actuator/health" -TimeoutSec 2).status -eq "UP"
        $up2 = (Invoke-RestMethod -Uri "http://127.0.0.1:9081/actuator/health" -TimeoutSec 2).status -eq "UP"
        if ($up1 -and $up2) { Write-Host "[run-pyagent] 服务已就绪"; return }
      } catch { }
      Start-Sleep -Milliseconds 500
    }
    Get-Content "reports\pyagent-server.log" -Tail 60 -ErrorAction SilentlyContinue
    throw "服务未在超时内就绪，日志见 reports/pyagent-server.log"
  }

  function Invoke-Eval([string]$Requires, [string]$Out) {
    Write-Host "[run-pyagent] 运行评测 --requires $Requires → $Out"
    & $Py "scripts/agent-eval/eval.py" `
      --base "http://127.0.0.1:9081/api/agent" `
      --rdmp "http://127.0.0.1:9081/api/rdmp" `
      --graph "http://127.0.0.1:9081/api/graph" `
      --runtime "http://127.0.0.1:9081/api/runtime" `
      --gateway "http://127.0.0.1:9080" `
      --requires $Requires --out $Out | Out-Host
    return $LASTEXITCODE
  }

  $script:ServerProcess = $null
  try {
    if ($NoEval) {
      Start-PyAgent "mock"
      Write-Host "[run-pyagent] 已启动，按 Ctrl+C 停止"
      if ($script:ServerProcess) { $script:ServerProcess.WaitForExit() }
      exit 0
    }
    $rc = 0
    switch ($Mode) {
      "mock" {
        Start-PyAgent "mock"
        $rc = Invoke-Eval "api,mock" "reports/pyagent-eval-api-mock.md"
      }
      "real" {
        Start-PyAgent $RealProvider
        $rc = Invoke-Eval "real" "reports/pyagent-eval-real.md"
      }
      "both" {
        Start-PyAgent "mock"
        $rc = Invoke-Eval "api,mock" "reports/pyagent-eval-api-mock.md"
        Stop-PyAgent
        Start-PyAgent $RealProvider
        $rc = Invoke-Eval "real" "reports/pyagent-eval-real.md"
      }
    }
    Write-Host "[run-pyagent] 完成（rc=$rc），评测报告位于 reports/"
    exit $rc
  } finally {
    Stop-PyAgent
  }
} finally {
  Pop-Location
}
