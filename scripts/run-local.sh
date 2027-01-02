#!/usr/bin/env sh
# 本地启动：加载 git 根 .env.local（含密码/密钥，不入库）后启动应用
# 用法: scripts/run-local.sh [profile]  默认 newland
set -e
cd "$(dirname "$0")/.."

if [ -f .env.local ]; then
  set -a
  . ./.env.local
  set +a
else
  echo "warn: .env.local not found, REDIS_PASSWORD/各密钥将为空" >&2
fi

# 本地裸跑缺省内部凭证：仅用于本机演示，与 Docker Compose 默认值一致；生产必须显式覆盖。
if [ -z "${RDMP_INTERNAL_TOKEN:-}" ]; then
  RDMP_INTERNAL_TOKEN="dev-internal-token-local-only"
  export RDMP_INTERNAL_TOKEN
  echo "warn: RDMP_INTERNAL_TOKEN 未设置，使用仅限本地演示的默认内部凭证" >&2
fi

PROFILE="${1:-newland}"
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active="$PROFILE"
