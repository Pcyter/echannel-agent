#!/usr/bin/env bash
# 内网演示一键启停（Linux / macOS / Git Bash）
#
# 用法：
#   scripts/demo-up.sh up                 # 起 gateway 8080 + app 8081(local/mock) + rdmp 8084
#   scripts/demo-up.sh up newland         # 走内部模型（需 NEWLAND_AUTH_TOKEN）
#   scripts/demo-up.sh up local --web     # 另起前端 dev server 5173（需先 npm install）
#   scripts/demo-up.sh up local --no-build
#   scripts/demo-up.sh down | status
#
# 前置：JDK 21；rdmp 需要本地 MySQL（默认库 rdmpdb，可用 RDMP_DB_* 覆盖）。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOG_DIR="$ROOT/logs"
PID_FILE="$LOG_DIR/demo.pids"
ACTION="${1:-up}"
PROFILE="local"
WITH_WEB=0
DO_BUILD=1

shift || true
for arg in "$@"; do
  case "$arg" in
    --web) WITH_WEB=1 ;;
    --no-build) DO_BUILD=0 ;;
    *) PROFILE="$arg" ;;
  esac
done

mkdir -p "$LOG_DIR"

step() { printf '\033[36m[demo]\033[0m %s\n' "$1"; }
warn() { printf '\033[33m[demo]\033[0m %s\n' "$1"; }
fail() { printf '\033[31m[demo]\033[0m %s\n' "$1"; }

# 加载根目录 .env.local（KEY=VALUE），导出给子进程（java 读取 ${REDIS_PASSWORD:} 等占位）
if [ -f "$ROOT/.env.local" ]; then
  set -a
  # shellcheck disable=SC1090
  . "$ROOT/.env.local"
  set +a
  step "已加载 .env.local"
else
  warn "未找到 .env.local，REDIS_PASSWORD / NEWLAND_BASE_URL 等将为空"
fi

# P6-2：config/datasource.yml 已不再带口令默认值（缺失时连库必失败），改由启动器为本地演示兜底。
# 只作用于本脚本拉起的进程，不会随配置产物进入联调/生产；真实口令请写进 .env.local（已 gitignore）。
if [ -z "${RDMP_DB_PASSWORD:-}" ]; then
  RDMP_DB_PASSWORD=123456
  export RDMP_DB_PASSWORD
  warn "未配置 RDMP_DB_PASSWORD，本次用本地开发缺省值；联调/生产请在 .env.local 显式设置"
fi

port_open() { # $1=port
  curl -s -o /dev/null -m 1 "http://127.0.0.1:$1/actuator/health" && return 0
  # 非 2xx 也说明端口可连（例如未放行 health 时的 4xx）
  [ "$(curl -s -o /dev/null -m 1 -w '%{http_code}' "http://127.0.0.1:$1/" 2>/dev/null)" != "000" ]
}

wait_port() { # $1=name $2=port $3=timeout
  local name="$1" port="$2" timeout="${3:-90}" i=0
  while [ "$i" -lt "$timeout" ]; do
    if port_open "$port"; then step "$name 端口 $port 就绪"; return 0; fi
    sleep 1; i=$((i + 1))
  done
  fail "$name 未在 ${timeout}s 内监听 $port"
  return 1
}

stop_all() {
  if [ ! -f "$PID_FILE" ]; then warn "未发现本脚本启动的进程（$PID_FILE 不存在）"; return 0; fi
  while read -r name pid; do
    [ -z "${pid:-}" ] && continue
    if kill -0 "$pid" 2>/dev/null; then
      step "停止 $name (pid=$pid)"
      pkill -TERM -P "$pid" 2>/dev/null || true
      kill -TERM "$pid" 2>/dev/null || true
    else
      step "$name (pid=$pid) 已不在运行"
    fi
  done < "$PID_FILE"
  rm -f "$PID_FILE"
  step "已停止"
}

status_all() {
  if [ ! -f "$PID_FILE" ]; then warn "无运行记录"; return 0; fi
  while read -r name pid; do
    [ -z "${pid:-}" ] && continue
    if kill -0 "$pid" 2>/dev/null; then echo "  $name  RUNNING  pid=$pid"; else echo "  $name  STOPPED  pid=$pid"; fi
  done < "$PID_FILE"
}

start_java() { # $1=name $2=jar
  local name="$1" jar="$2"
  local log="$LOG_DIR/demo-$name.log"
  step "启动 $name（profile=$PROFILE）→ $log"
  nohup java -jar "$jar" --spring.profiles.active="$PROFILE" >"$log" 2>&1 &
  echo "$name $!" >> "$PID_FILE"
}

case "$ACTION" in
  down) stop_all; exit 0 ;;
  status) status_all; exit 0 ;;
  up) ;;
  *) fail "未知动作：$ACTION（可用 up|down|status）"; exit 2 ;;
esac

command -v java >/dev/null 2>&1 || { fail "未找到 java，请先安装 JDK 21"; exit 1; }

APP_JAR="$ROOT/echannel-agent-app/target/echannel-agent.jar"
RDMP_JAR="$ROOT/echannel-agent-rdmp/target/echannel-agent-rdmp.jar"
GATEWAY_JAR="$ROOT/echannel-agent-gateway/target/echannel-agent-gateway.jar"

if [ "$DO_BUILD" -eq 1 ] && { [ ! -f "$APP_JAR" ] || [ ! -f "$RDMP_JAR" ] || [ ! -f "$GATEWAY_JAR" ]; }; then
  step "缺少 jar，执行 mvn -q -DskipTests package …"
  ( cd "$ROOT" && mvn -q -DskipTests package ) || { fail "mvn package 失败"; exit 1; }
fi
for jar in "$GATEWAY_JAR" "$APP_JAR" "$RDMP_JAR"; do
  [ -f "$jar" ] || { fail "缺少 jar：$jar"; exit 1; }
done

for port in 8080 8081 8084; do
  if port_open "$port"; then fail "端口 $port 已被占用，请先停止旧进程"; exit 1; fi
done

: > "$PID_FILE"
start_java gateway "$GATEWAY_JAR"
start_java app "$APP_JAR"
start_java rdmp "$RDMP_JAR"

failed=0
wait_port gateway 8080 120 || failed=1
wait_port app 8081 120 || failed=1
wait_port rdmp 8084 120 || failed=1

if [ "$WITH_WEB" -eq 1 ]; then
  if [ ! -d "$ROOT/echannel-agent-web/node_modules" ]; then
    warn "前端未安装依赖：cd echannel-agent-web && npm install（本次跳过）"
  elif port_open 5173; then
    warn "5173 已被占用，跳过前端 dev server"
  else
    step "启动前端 dev server → $LOG_DIR/demo-web.log"
    ( cd "$ROOT/echannel-agent-web" && nohup npm run dev >"$LOG_DIR/demo-web.log" 2>&1 & echo "web $!" >> "$PID_FILE" )
    wait_port web 5173 90 || failed=1
  fi
fi

echo
echo "================ 内网演示已启动 ================"
echo "  前端控制台   http://localhost:5173   （--web 时可用）"
echo "  网关         http://localhost:8080/actuator/health"
echo "  需求平台     http://localhost:8084/actuator/health"
echo "  Agent 对话   http://localhost:8081/actuator/health"
echo "  日志目录     logs/demo-*.log"
echo "  停止命令     scripts/demo-up.sh down"
echo "================================================"

if [ "$failed" -ne 0 ]; then
  fail "部分服务未就绪，日志尾部："
  for name in gateway app rdmp web; do
    [ -f "$LOG_DIR/demo-$name.log" ] && { echo "--- $name ---"; tail -n 20 "$LOG_DIR/demo-$name.log"; }
  done
  exit 1
fi

cat <<'TIPS'
提示：
  1) 首次演示前先建库：mysql -uroot -p < scripts/mysql/01_schema.sql，再执行 02_dict_init.sql 与 03_dict_item_version.sql
  2) rdmp 接口报错时先查 MySQL：默认库 rdmpdb，可用 RDMP_DB_URL/RDMP_DB_USER/RDMP_DB_PASSWORD 覆盖
  3) 演示身份用请求头 X-User-Id（无鉴权，仅限内网；审批人校验是防误操作的软约束）
  4) 需要真实模型时：export NEWLAND_AUTH_TOKEN=... 后重跑 up newland
TIPS
