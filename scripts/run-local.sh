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

PROFILE="${1:-newland}"
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active="$PROFILE"
