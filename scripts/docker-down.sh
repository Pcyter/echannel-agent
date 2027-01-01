#!/usr/bin/env sh
# 停止 echannel-agent Docker 栈。
# 默认保留全部数据卷；只有显式 --volumes 才清理卷（含 MySQL/Redis 数据，不可逆）。
# 用法：
#   sh scripts/docker-down.sh
#   sh scripts/docker-down.sh --volumes            # 删除数据卷
#   sh scripts/docker-down.sh --volumes --yes      # 跳过确认（危险）
set -eu
. "$(dirname -- "$0")/docker-lib.sh"

env_file_arg=""
with_volumes=""
assume_yes=""
while [ $# -gt 0 ]; do
    case "$1" in
        --env-file) env_file_arg="$2"; shift 2 ;;
        --volumes|-v) with_volumes="-v"; shift ;;
        --yes|-y) assume_yes="1"; shift ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

assert_docker_ready
env_file="$(ensure_env_file "$env_file_arg")"

args="down"
if [ -n "$with_volumes" ]; then
    if [ "$assume_yes" != "1" ]; then
        printf '将删除全部 compose 数据卷（含 MySQL/Redis 数据），不可恢复。输入 yes 继续: '
        read -r answer
        if [ "$answer" != "yes" ]; then
            echo "[docker] 已取消，未执行清理。"
            exit 1
        fi
    fi
    args="down -v"
fi

# shellcheck disable=SC2086
compose_cmd "$env_file" $args
if [ -z "$with_volumes" ]; then
    echo "[docker] 容器已停止，数据卷保留。"
else
    echo "[docker] 容器与数据卷已删除。"
fi
