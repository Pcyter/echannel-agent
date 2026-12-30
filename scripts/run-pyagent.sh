#!/usr/bin/env bash
# 一键启动/验收 pyagent（单进程双端口 9080 网关 + 9081 直连）
# 用法：
#   bash scripts/run-pyagent.sh                      # mock 模式：建库 → 启动 → eval --requires api,mock
#   bash scripts/run-pyagent.sh --reset-db           # 重建 rdmpdb 后执行
#   bash scripts/run-pyagent.sh --mode real          # 真实 provider 跑 --requires real（REAL_PROVIDER 默认 newland）
#   bash scripts/run-pyagent.sh --mode both          # 先后跑 mock 与 real
#   bash scripts/run-pyagent.sh --no-eval            # 只启动，不跑评测（Ctrl+C 停止）
set -uo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR" || exit 1

MODE="mock"
RESET_DB=0
RUN_EVAL=1
while [ $# -gt 0 ]; do
  case "$1" in
    --mode) MODE="${2:-mock}"; shift 2 ;;
    --mode=*) MODE="${1#*=}"; shift ;;
    --reset-db) RESET_DB=1; shift ;;
    --no-eval) RUN_EVAL=0; shift ;;
    -h|--help)
      sed -n '2,9p' "$0"
      exit 0
      ;;
    *) echo "未知参数: $1" >&2; exit 2 ;;
  esac
done

if [ -n "${PYTHON_BIN:-}" ]; then
  PY="$PYTHON_BIN"
elif [ -x ".venv/Scripts/python.exe" ]; then
  PY=".venv/Scripts/python.exe"
elif [ -x ".venv/bin/python" ]; then
  PY=".venv/bin/python"
elif command -v python3.12 >/dev/null 2>&1; then
  PY="python3.12"
else
  PY="python3"
fi

echo "[run-pyagent] Python: $PY ($("$PY" --version 2>&1))"
"$PY" - <<'PYEOF'
import sys
if sys.version_info < (3, 12):
    print("[run-pyagent] 需要 Python 3.12+（当前 %s）。可用 uv sync 创建 .venv 或设置 PYTHON_BIN。" % sys.version.split()[0], file=sys.stderr)
    raise SystemExit(1)
PYEOF
if [ $? -ne 0 ]; then exit 1; fi

mkdir -p reports data

# 1. 数据库：01→04
INIT_ARGS=""
if [ "$RESET_DB" = "1" ]; then INIT_ARGS="--reset"; fi
"$PY" scripts/init_rdmp_db.py $INIT_ARGS
if [ $? -ne 0 ]; then echo "[run-pyagent] 数据库初始化失败" >&2; exit 1; fi

SERVER_PID_FILE="reports/pyagent-server.pid"

stop_server() {
  if [ -f "$SERVER_PID_FILE" ]; then
    local pid
    pid="$(cat "$SERVER_PID_FILE" 2>/dev/null || true)"
    if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
      kill "$pid" 2>/dev/null || true
      sleep 1
      kill -9 "$pid" 2>/dev/null || true
    fi
    rm -f "$SERVER_PID_FILE"
  fi
}
trap stop_server EXIT

wait_healthy() {
  local i=0
  while [ "$i" -lt 120 ]; do
    if curl -fsS -m 2 "http://127.0.0.1:9080/actuator/health" 2>/dev/null | grep -q '"UP"' \
      && curl -fsS -m 2 "http://127.0.0.1:9081/actuator/health" 2>/dev/null | grep -q '"UP"'; then
      return 0
    fi
    i=$((i + 1))
    sleep 0.5
  done
  return 1
}

start_server() {
  local provider="$1"
  stop_server
  echo "[run-pyagent] 启动 pyagent（MODEL_PROVIDER=$provider，9080/9081）..."
  MODEL_PROVIDER="$provider" nohup "$PY" -m pyagent.main > reports/pyagent-server.log 2>&1 &
  echo $! > "$SERVER_PID_FILE"
  if ! wait_healthy; then
    echo "[run-pyagent] 服务未在超时内就绪，日志见 reports/pyagent-server.log" >&2
    tail -n 60 reports/pyagent-server.log >&2 || true
    return 1
  fi
  echo "[run-pyagent] 服务已就绪"
  return 0
}

run_eval() {
  local requires="$1" out="$2"
  echo "[run-pyagent] 运行评测 --requires $requires → $out"
  "$PY" scripts/agent-eval/eval.py \
    --base    "http://127.0.0.1:9081/api/agent" \
    --rdmp    "http://127.0.0.1:9081/api/rdmp" \
    --graph   "http://127.0.0.1:9081/api/graph" \
    --runtime "http://127.0.0.1:9081/api/runtime" \
    --gateway "http://127.0.0.1:9080" \
    --requires "$requires" \
    --out "$out"
  return $?
}

if [ "$RUN_EVAL" = "0" ]; then
  start_server "mock" || exit 1
  echo "[run-pyagent] 已启动，按 Ctrl+C 停止"
  wait
fi

RC=0
case "$MODE" in
  mock)
    start_server "mock" || exit 1
    run_eval "api,mock" "reports/pyagent-eval-api-mock.md" || RC=$?
    ;;
  real)
    REAL_PROVIDER="${REAL_PROVIDER:-newland}"
    start_server "$REAL_PROVIDER" || exit 1
    run_eval "real" "reports/pyagent-eval-real.md" || RC=$?
    ;;
  both)
    start_server "mock" || exit 1
    run_eval "api,mock" "reports/pyagent-eval-api-mock.md" || RC=$?
    stop_server
    REAL_PROVIDER="${REAL_PROVIDER:-newland}"
    start_server "$REAL_PROVIDER" || exit 1
    run_eval "real" "reports/pyagent-eval-real.md" || RC=$?
    ;;
  *)
    echo "未知 --mode: $MODE（允许 mock|real|both）" >&2
    exit 2
    ;;
esac

echo "[run-pyagent] 完成（rc=$RC），评测报告位于 reports/"
exit $RC
