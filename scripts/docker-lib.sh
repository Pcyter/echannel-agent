#!/usr/bin/env sh
# echannel-agent Docker 脚本公共函数（POSIX sh）
set -eu

docker_root() {
    CDPATH= cd -- "$(dirname -- "$0")/.." && pwd
}

env_file_path() {
    root="$(docker_root)"
    f="${1:-.env.docker}"
    case "$f" in
        /*) printf '%s\n' "$f" ;;
        *) printf '%s/%s\n' "$root" "$f" ;;
    esac
}

ensure_env_file() {
    f="$(env_file_path "${1:-}")"
    if [ ! -f "$f" ]; then
        cp "$(docker_root)/.env.docker.example" "$f"
        echo "[docker] 已从样例创建 $f；默认仅适合本地演示，请按需修改密码/密钥。" >&2
    fi
    printf '%s\n' "$f"
}

assert_docker_ready() {
    docker info --format '{{.ServerVersion}}' >/dev/null 2>&1 || {
        echo "Docker daemon 不可用：请先启动 Docker Desktop/Engine 后重试。" >&2
        exit 1
    }
    docker compose version >/dev/null 2>&1 || {
        echo "未找到 docker compose v2 插件。" >&2
        exit 1
    }
}

compose_cmd() {
    env_file="$1"; shift
    root="$(docker_root)"
    if [ "${DRY_RUN:-0}" = "1" ]; then
        echo "[dry-run] docker compose --project-directory $root --env-file $env_file $*"
        return 0
    fi
    if [ "${SANDBOX:-0}" = "1" ]; then
        (cd "$root" && docker compose --project-directory "$root" \
            -f "$root/docker-compose.yml" \
            -f "$root/docker-compose.sandbox.yml" \
            --env-file "$env_file" "$@")
    else
        (cd "$root" && docker compose --project-directory "$root" \
            -f "$root/docker-compose.yml" --env-file "$env_file" "$@")
    fi
}

wait_healthy() {
    env_file="$1"; timeout="${2:-240}"; shift 2 || true
    root="$(docker_root)"
    if [ "$#" -eq 0 ]; then
        set -- $(compose_cmd "$env_file" config --services)
    fi
    deadline=$(( $(date +%s) + timeout ))
    echo "[docker] 等待容器健康检查..."
    while [ "$(date +%s)" -lt "$deadline" ]; do
        if docker compose --project-directory "$root" -f "$root/docker-compose.yml" \
            --env-file "$env_file" ps --format '{{.Service}} {{.Health}}' 2>/dev/null | \
            awk -v wanted="$*" '
                BEGIN { n=split(wanted, a, " "); for (i=1;i<=n;i++) want[a[i]]=1 }
                {
                    if (n > 0 && !($1 in want)) next
                    total++
                    if ($2 != "healthy" && $2 != "none" && $2 != "") bad++
                }
                END { exit (total > 0 && total >= n && bad == 0) ? 0 : 1 }
            '; then
            echo "[docker] 目标服务健康检查通过。"
            return 0
        fi
        sleep 4
    done
    docker compose --project-directory "$root" -f "$root/docker-compose.yml" --env-file "$env_file" ps
    echo "等待服务健康超时（${timeout}s）；请查看上方状态与 docker logs。" >&2
    return 1
}

show_urls() {
    env_file="$1"
    web=8088; gw=8080; my=13306; rd=16379
    if [ -f "$env_file" ]; then
        web="$(grep -E '^WEB_HTTP_PORT=' "$env_file" | tail -1 | cut -d= -f2 || true)"; web="${web:-8088}"
        gw="$(grep -E '^GATEWAY_HOST_PORT=' "$env_file" | tail -1 | cut -d= -f2 || true)"; gw="${gw:-8080}"
        my="$(grep -E '^MYSQL_HOST_PORT=' "$env_file" | tail -1 | cut -d= -f2 || true)"; my="${my:-13306}"
        rd="$(grep -E '^REDIS_HOST_PORT=' "$env_file" | tail -1 | cut -d= -f2 || true)"; rd="${rd:-16379}"
    fi
    cat <<EOF

访问入口：
  前端控制台  http://localhost:${web}
  网关健康    http://localhost:${gw}/actuator/health
  MySQL       127.0.0.1:${my}（容器内 mysql:3306）
  Redis       127.0.0.1:${rd}（容器内 redis:6379）
EOF
}
