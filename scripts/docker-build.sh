#!/usr/bin/env sh
# 构建 echannel-agent 镜像（全部或指定服务）
# 用法：
#   sh scripts/docker-build.sh                      # 全部服务
#   sh scripts/docker-build.sh runtime web          # 指定服务
#   SANDBOX=1 sh scripts/docker-build.sh runtime    # 合并沙箱覆盖
set -eu
. "$(dirname -- "$0")/docker-lib.sh"

services=""
env_file_arg=""
no_cache=""
while [ $# -gt 0 ]; do
    case "$1" in
        --env-file) env_file_arg="$2"; shift 2 ;;
        --no-cache) no_cache="--no-cache"; shift ;;
        *) services="$services $1"; shift ;;
    esac
done

assert_docker_ready
env_file="$(ensure_env_file "$env_file_arg")"

set -- build $no_cache $services
echo "[docker] 构建：docker compose $*"
compose_cmd "$env_file" "$@"
echo "[docker] 构建完成。"
