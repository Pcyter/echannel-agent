#!/usr/bin/env sh
# 查看 echannel-agent 容器日志
# 用法：
#   sh scripts/docker-logs.sh                # 全部服务，跟踪输出
#   sh scripts/docker-logs.sh app            # 单服务
#   NO_FOLLOW=1 sh scripts/docker-logs.sh app
#   TAIL=200 sh scripts/docker-logs.sh app
set -eu
. "$(dirname -- "$0")/docker-lib.sh"

env_file_arg=""
tail_lines="${TAIL:-100}"
follow="-f"
services=""
while [ $# -gt 0 ]; do
    case "$1" in
        --env-file) env_file_arg="$2"; shift 2 ;;
        --tail) tail_lines="$2"; shift 2 ;;
        --no-follow) follow=""; shift ;;
        *) services="$services $1"; shift ;;
    esac
done
if [ "${NO_FOLLOW:-0}" = "1" ]; then follow=""; fi

assert_docker_ready
env_file="$(ensure_env_file "$env_file_arg")"

# shellcheck disable=SC2086
compose_cmd "$env_file" logs --tail "$tail_lines" $follow $services
