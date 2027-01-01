#!/usr/bin/env sh
# 查看 echannel-agent 容器状态
# 用法：
#   sh scripts/docker-ps.sh
#   sh scripts/docker-ps.sh app
set -eu
. "$(dirname -- "$0")/docker-lib.sh"

env_file_arg=""
services=""
while [ $# -gt 0 ]; do
    case "$1" in
        --env-file) env_file_arg="$2"; shift 2 ;;
        *) services="$services $1"; shift ;;
    esac
done

assert_docker_ready
env_file="$(ensure_env_file "$env_file_arg")"

# shellcheck disable=SC2086
compose_cmd "$env_file" ps $services
