#!/usr/bin/env sh
# 启动 echannel-agent 全量 Docker 栈（默认八服务）
# 用法：
#   sh scripts/docker-up.sh                          # 全量构建并启动
#   sh scripts/docker-up.sh gateway app runtime rdmp graph
#   NO_BUILD=1 sh scripts/docker-up.sh
#   SANDBOX=1 sh scripts/docker-up.sh runtime
set -eu
. "$(dirname -- "$0")/docker-lib.sh"

services=""
env_file_arg=""
timeout="${WAIT_TIMEOUT:-240}"
build_arg="--build"
while [ $# -gt 0 ]; do
    case "$1" in
        --env-file) env_file_arg="$2"; shift 2 ;;
        --timeout) timeout="$2"; shift 2 ;;
        --no-build) build_arg=""; shift ;;
        *) services="$services $1"; shift ;;
    esac
done
if [ "${NO_BUILD:-0}" = "1" ]; then build_arg=""; fi

assert_docker_ready
env_file="$(ensure_env_file "$env_file_arg")"

set -- up -d $build_arg $services
echo "[docker] 启动：docker compose $*"
compose_cmd "$env_file" "$@"

wait_healthy "$env_file" "$timeout" $services
show_urls "$env_file"
