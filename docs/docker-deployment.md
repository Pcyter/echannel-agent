# Docker 全量部署与运维手册

本文档覆盖 `docker compose` 全量栈：MySQL 8、Redis 7、五个 Spring Boot 后端服务和 Nginx 前端，共 8 个服务，以及上线检查、巡检、备份恢复、升级回滚和常见故障处置。本机开发进程启动仍使用 `scripts/demo-up.*`，两者互不替代。

日常运维可直接跳到 [第 14 节：上线与日常巡检](#14-上线与日常巡检)、[第 15 节：备份与恢复](#15-备份与恢复)、[第 16 节：升级回滚与配置变更](#16-升级回滚与配置变更) 和 [第 18 节：故障应急处置](#18-故障应急处置)。

## 1. 服务与端口

| 服务 | 容器端口 | 宿主机默认端口 | 说明 |
| --- | ---: | ---: | --- |
| `web` | 80 | **8088** | Vue 控制台静态资源 + Nginx `/api` 反代 |
| `gateway` | 8080 | 8080 | 统一入口与路由 |
| `app` | 8081 | 8081 | Agent HTTP 接入 |
| `runtime` | 8082 | 8082 | AgentScope 问答运行时 |
| `rdmp` | 8084 | 8084 | 需求平台与 MySQL 数据面 |
| `graph` | 8085 | 8085 | 需求审批 Graph 工作流 |
| `mysql` | 3306 | **13306** | 避让本机已有 MySQL 3306 |
| `redis` | 6379 | **16379** | 避让本机已有 Redis 6379 |

容器之间固定使用服务名：`mysql:3306`、`redis:6379`、`gateway:8080`、`app:8081`、`runtime:8082`、`rdmp:8084`、`graph:8085`。因此即使宿主机 3306/6379 已运行实例，也不需要停止它们。

## 2. 前置条件

- Docker Engine 24+ 或 Docker Desktop，且 Compose v2 可用：`docker compose version`。
- 能访问 Maven 依赖源。若内网私服不可达，后端镜像构建会在 Maven 依赖下载阶段失败；可通过 BuildKit secret 挂载本机 `settings.xml`（见“Maven 私服凭据”）。
- 首次构建需要拉取 `maven:3.9-eclipse-temurin-21`、`eclipse-temurin:21-jre-jammy`、`node:22-alpine`、`nginx:1.27-alpine`、`mysql:8.0`、`redis:7-alpine`。
- 模型密钥不是必需项：`SPRING_PROFILES_ACTIVE=local` 时使用 Mock/本地行为；需要真实模型时再填写 `.env.docker`。

## 3. 快速开始（Windows PowerShell）

```powershell
cd E:\workspace\echannel-agent

# 首次：从样例生成 .env.docker（脚本也会自动复制），按环境修改密码/密钥
Copy-Item .env.docker.example .env.docker

# 构建并启动全部 8 个服务，等待健康检查
powershell -ExecutionPolicy Bypass -File scripts/docker-up.ps1

# 查看状态与日志
powershell -ExecutionPolicy Bypass -File scripts/docker-ps.ps1
powershell -ExecutionPolicy Bypass -File scripts/docker-logs.ps1 -Service gateway
```

Linux / macOS / Git Bash：

```bash
cp .env.docker.example .env.docker
sh scripts/docker-up.sh
sh scripts/docker-ps.sh
sh scripts/docker-logs.sh gateway
```

启动成功后访问：

- 前端控制台：<http://localhost:8088>
- 网关健康：<http://localhost:8080/actuator/health>
- 中间件宿主端口：MySQL `127.0.0.1:13306`，Redis `127.0.0.1:16379`

## 4. 等价原生命令

```bash
# 构建并启动
docker compose --env-file .env.docker up -d --build

# 状态 / 日志
docker compose --env-file .env.docker ps
docker compose --env-file .env.docker logs -f gateway app

# 停止（保留 MySQL/Redis/运行数据卷）
docker compose --env-file .env.docker down

# 停止并删除全部数据卷（含数据库，不可逆）
docker compose --env-file .env.docker down -v
```

脚本封装了 env 文件检查、Docker daemon 检查、健康等待和访问地址输出；CI 或熟悉 Compose 的环境可直接使用原生命令。

## 5. MySQL 初始化

MySQL 容器首次使用空数据卷启动时，会按文件名顺序执行：

1. `deploy/mysql/init/00-use-database.sql`：显式创建并切换到 `rdmpdb`。
2. `scripts/mysql/01_schema.sql`
3. `scripts/mysql/02_dict_init.sql`
4. `scripts/mysql/03_dict_item_version.sql`
5. `scripts/mysql/04_requirement_project_id_nullable.sql`
6. `scripts/mysql/05_user_auth.sql`

这些脚本以只读方式挂载到 `/docker-entrypoint-initdb.d`。`05_user_auth.sql` 幂等补充用户表和内置账号占位行，初始密码由 rdmp 首次启动时按 `RDMP_ADMIN_INITIAL_PASSWORD` 回填。**已有数据卷重启不会重新初始化**；已有数据库升级仍按原流程手工执行 SQL。

连接信息：

- 容器内：`mysql:3306`，数据库 `rdmpdb`。
- 宿主机：`127.0.0.1:13306`。
- 业务账号默认 `rdmp`，密码来自 `MYSQL_PASSWORD`/`RDMP_DB_PASSWORD`；root 密码来自 `MYSQL_ROOT_PASSWORD`。

## 6. Redis 配置

Redis 容器启用 AOF 与密码，密码变量为 `REDIS_PASSWORD`；app/runtime 使用同一变量连接 `redis:6379`。默认宿主端口为 `16379`。

如需从宿主机客户端连接：

```bash
redis-cli -h 127.0.0.1 -p 16379 -a "$REDIS_PASSWORD" ping
```

注意：这里连接的是 **Docker 内置 Redis**。若要让容器连接宿主机已有的 Redis（而非内置容器），见第 9 节。

### 6.1 用户长期记忆 Key

生产 profile 下，用户级长期画像存放在同一个 Redis 实例，默认前缀为 `nxch:agent:user-profile:`；实际 key 会追加归一化 userId 的 SHA-256，不直接暴露原始用户标识。它与 `nxch:agent:session:`、Harness 的 `state/store/snapshot/guard` 前缀分离，TTL 由 `AGENT_PROFILE_MEMORY_TTL_DAYS` 控制（默认 365 天），仅成功写入或更新时续期，只读不续期。

多副本 app/runtime 必须连接同一 Redis，否则用户在副本 A 保存的画像不会被副本 B 读取。可用以下命令只查看画像 key 数量与 TTL（不要在日志或工单中粘贴 value，value 可能包含用户工作背景）：

```bash
docker compose --env-file .env.docker exec -T redis sh -c \
  'redis-cli -a "$REDIS_PASSWORD" --no-auth-warning --scan --pattern "nxch:agent:user-profile:*" | wc -l'
```

## 7. 前端与 Nginx

前端镜像采用多阶段构建：Node 22 执行 `npm ci && npm run build`，Nginx 托管 `echannel-agent-web/dist`。Nginx 配置位于 `deploy/nginx/default.conf`：

- `/assets/` 使用长期缓存；
- `/api/` 原样转发到 Compose 服务 `gateway:8080`；配置使用 Docker 内置 DNS（`127.0.0.11`）和变量上游，`proxy_pass` 不附加 URI 尾缀，保留 `/api/...` 完整路径，也避免 Nginx 启动时 gateway 尚未就绪而解析失败；
- 关闭 `proxy_buffering`，`proxy_read_timeout 300s`，支持 SSE/AG-UI 长连接；
- SPA 路由使用 `try_files $uri $uri/ /index.html`。

构建期变量在 `.env.docker` 中：`VITE_API_BASE`、`VITE_GATEWAY_URL`、`VITE_WORKFLOW_WRITE_PATH`。修改这些变量后必须重新构建 web 镜像：

```bash
docker compose --env-file .env.docker build web
docker compose --env-file .env.docker up -d web
```

## 8. 常用脚本

| 操作 | PowerShell | Shell |
| --- | --- | --- |
| 构建全部镜像 | `scripts/docker-build.ps1` | `sh scripts/docker-build.sh` |
| 构建单个服务 | `scripts/docker-build.ps1 -Service runtime,web` | `sh scripts/docker-build.sh runtime web` |
| 启动全量栈 | `scripts/docker-up.ps1` | `sh scripts/docker-up.sh` |
| 仅后端五服务 | `scripts/docker-up.ps1 -Service gateway,app,runtime,rdmp,graph` | `sh scripts/docker-up.sh gateway app runtime rdmp graph` |
| 查看状态 | `scripts/docker-ps.ps1` | `sh scripts/docker-ps.sh` |
| 跟踪日志 | `scripts/docker-logs.ps1 -Service app` | `sh scripts/docker-logs.sh app` |
| 停止并保留数据 | `scripts/docker-down.ps1` | `sh scripts/docker-down.sh` |
| 停止并删卷 | `scripts/docker-down.ps1 -Volumes` | `sh scripts/docker-down.sh --volumes` |

`-Service gateway,app,runtime,rdmp,graph` 仍会按 Compose 依赖启动 `mysql`、`redis`，因为 rdmp/app/runtime 依赖它们。

## 9. 复用外部 MySQL/Redis（不使用内置中间件）

默认全量栈会启动内置 `mysql`/`redis`，数据保存在 Docker 命名卷。若要复用宿主机或远程已有的 MySQL/Redis：

1. 新建 `docker-compose.external.yml`（该文件可按部署环境自行维护，不默认入库），把内置 `mysql`、`redis` 放入独立 profile，再让五个后端通过 `extra_hosts` 访问宿主机网关；示例：

```yaml
services:
  mysql:
    profiles: ["internal-middleware"]
  redis:
    profiles: ["internal-middleware"]
  rdmp:
    extra_hosts: ["host.docker.internal:host-gateway"]
    depends_on: !reset {}
    environment:
      RDMP_DB_URL: jdbc:mysql://host.docker.internal:3306/rdmpdb?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false
      RDMP_DB_USER: rdmp
      RDMP_DB_PASSWORD: ${EXTERNAL_MYSQL_PASSWORD:?set EXTERNAL_MYSQL_PASSWORD}
  app:
    extra_hosts: ["host.docker.internal:host-gateway"]
    depends_on: !reset {}
    environment:
      REDIS_HOST: host.docker.internal
      REDIS_PORT: "6379"
      REDIS_PASSWORD: ${EXTERNAL_REDIS_PASSWORD:?set EXTERNAL_REDIS_PASSWORD}
  runtime:
    extra_hosts: ["host.docker.internal:host-gateway"]
    depends_on: !reset {}
    environment:
      REDIS_HOST: host.docker.internal
      REDIS_PORT: "6379"
      REDIS_PASSWORD: ${EXTERNAL_REDIS_PASSWORD:?set EXTERNAL_REDIS_PASSWORD}
```

2. 启动时显式合并 override，并只启动五个后端（web 可选）：

```bash
docker compose --env-file .env.docker \
  -f docker-compose.yml -f docker-compose.external.yml \
  up -d gateway app runtime rdmp graph
```

3. 宿主机 MySQL/Redis 地址在 Docker Desktop 下通常使用 `host.docker.internal`；Linux Docker Engine 需保留示例中的 `extra_hosts`。宿主机 Redis 若只监听 `127.0.0.1:6379`，容器经网关地址无法连接，需要让 Redis 监听容器可达网卡（如 `bind 0.0.0.0`，并配合防火墙/密码），或改用远程地址。
4. `depends_on: !reset {}` 使用 Compose 2.24+ 的标签清除默认的 mysql/redis 依赖；不能只加 profile 而保留依赖，否则会报 `depends on undefined service`。不要只把 `RDMP_DB_URL`/`REDIS_HOST` 改成外部地址就认为内置服务已停用：只要默认 `docker-compose.yml` 中定义了 `mysql`/`redis`，全量 `up` 仍会创建它们；因此外部中间件场景必须同时使用 profile 和依赖重置，并只列出后端服务。

## 10. Runtime Docker 沙箱

默认配置：

- `AGENT_HARNESS_SANDBOX_ENABLED=false`；
- 不挂载 `/var/run/docker.sock`；
- 不使用 `privileged`。

需要 Harness Docker 沙箱时，显式合并 override：

```bash
docker compose --env-file .env.docker \
  -f docker-compose.yml -f docker-compose.sandbox.yml \
  up -d app runtime
```

override 会同时为 app（默认内嵌运行时）和独立 runtime 挂载宿主机 Docker socket 并开启沙箱。**挂载 Docker socket 等价于宿主机 root 级权限**，仅限隔离测试机；开启后若 daemon 不可达，runtime 会拒绝执行沙箱工具且不回退宿主 shell。

## 11. Maven 私服凭据

容器内 Maven 构建默认使用镜像内全局配置。若需要本机 `~/.m2/settings.xml` 中的私服凭据，可使用 BuildKit secret（不会写入镜像层）：

```bash
docker build \
  --secret id=maven_settings,src="$USERPROFILE/.m2/settings.xml" \
  -f echannel-agent-runtime/Dockerfile \
  -t echannel-agent-runtime:dev .
```

使用 `docker compose build` 时，可在 compose 的对应服务 `build` 下配置 `secrets`，或先执行 `docker build` 产出镜像后再 `compose up --no-build`。不要把含密码的 `settings.xml` 复制进 Dockerfile 或提交到仓库。

## 12. 数据卷与清理

默认命名卷：`mysql-data`、`redis-data`、`graph-checkpoints`、`runtime-a2a-tasks`、`runtime-workspace`、`app-workspace`、`app-logs`、`runtime-logs`、`graph-logs`、`user-skills`、`skills-global`、`model-config`。

普通 `down`/`restart` 保留数据。`down -v` 会删除全部卷，包括 MySQL 业务数据；脚本会要求输入 `yes` 确认。

**模型配置卷（add-zhipu-model-routing）**：`model-config` 挂载到 app 的 `/app/data/model-config`（可写）与 runtime 的同一路径（只读），配置文件固定为 `/app/data/model-config/model-config.json`，对应 `AGENT_MODEL_ROUTING_CONFIG_FILE`。管理员在「模型管理」保存后，app 原子替换该 JSON；runtime 在下一轮对话取路由快照时按文件修改时间与大小惰性重载，无需重启。备份该卷即可保全模型接入与路由角色；文件可能含环境变量引用名但不应提交到 Git。多副本部署时 app/runtime 必须共享同一存储（NFS/云盘），或后续改为数据库托管。

**用户技能卷（add-user-skills）**：`user-skills`（个人技能，`USER_SKILLS_ROOT=/app/data/user-skills`）由 app 与 runtime 共享；`skills-global`（全局技能，`USER_SKILLS_GLOBAL_ROOT=/app/data/skills-global`）对 **runtime 只读挂载（`:ro`，运行时进程写全局目录会被 OS 层拒绝）**，仅 app（admin 全局写句柄）可写。备份这两卷即可完整保全技能资产；全局技能删除移入卷内 `.trash` 保留 7 天自动过期。多副本部署时两目录必须共享同一存储（NFS/云盘），并把 JVM 内技能写锁替换为 Redis 锁（`nxch:agent:skill-lock:` 前缀）。对话内总开关 `AGENT_USER_SKILLS_ENABLED`（缺省 true）。经网关上传技能包的体积上限由网关 multipart 配置限制（12 MB，`echannel-agent-gateway/src/main/resources/application.yml`），超过返回可读错误。

长期画像不是独立卷：使用 `redis` 后端时位于 `redis-data` 卷内的 `nxch:agent:user-profile:*` key；使用默认 `memory` 后端时仅存在于 app/runtime 进程内存，容器重建后丢失。删除 Redis 数据卷会同时删除会话、Harness 状态和用户画像，不能把它当成只清理画像的手段。需要按用户彻底删除时，优先让用户在前端「我的长期记忆」面板单条删除或二次确认清空，也可调用 `DELETE /api/v1/profile/memory/{field}` 或 `DELETE /api/v1/profile/memory?all=true`；直接 `DEL` Redis key 属于运维兜底，操作前必须确认 key 后缀且先备份。

## 13. 常见问题

- **端口被占用**：修改 `.env.docker` 中的 `WEB_HTTP_PORT`、`MYSQL_HOST_PORT`、`REDIS_HOST_PORT` 或后端 `*_HOST_PORT` 后重新 `up`。
- **MySQL 密码错误/初始化未执行**：确认 `.env.docker` 中 `MYSQL_PASSWORD` 与 `RDMP_DB_PASSWORD` 一致；若曾用不同密码初始化空卷，需 `down -v` 删除 `mysql-data` 后重新初始化。
- **Redis 认证失败**：确认 Redis 服务与 app/runtime 使用同一个 `REDIS_PASSWORD`；密码中的 `$`、`#` 等特殊字符在 `.env` 中按 Compose env 文件字面量处理，避免在 shell 中二次展开。
- **后端启动但接口报数据库错误**：Actuator health 只证明进程存活；检查 rdmp 日志与 `docker compose exec mysql mysqladmin ping`，并用需求只读接口验证。
- **前端 `/api` 404 或 SSE 缓冲**：确认使用仓库提供的 `deploy/nginx/default.conf`，`proxy_pass` 不能加尾斜杠；流式接口需要 `proxy_buffering off`。
- **构建慢/依赖超时**：先在宿主机确认 VPN/私服可达，或配置 Maven 缓存与 BuildKit secret；npm 构建可设置镜像 registry 构建参数。
- **旧根 Dockerfile 命令失效**：根 `Dockerfile` 已移除。统一改用 `docker compose build` 或 `docker build -f echannel-agent-<service>/Dockerfile .`，构建上下文必须是仓库根。

## 14. 上线与日常巡检

以下命令默认在仓库根目录执行，并使用 `.env.docker`。若使用其他环境文件，给 Compose 命令追加 `--env-file <文件>`，给 PowerShell 脚本追加 `-EnvFile <文件>`，给 Shell 脚本追加 `--env-file <文件>`。

### 14.1 上线前检查

1. **修改默认密钥**：至少替换 `MYSQL_ROOT_PASSWORD`、`MYSQL_PASSWORD`、`RDMP_DB_PASSWORD`、`REDIS_PASSWORD` 和 `RDMP_ADMIN_INITIAL_PASSWORD`；确认 `MYSQL_PASSWORD` 与 `RDMP_DB_PASSWORD` 相同。
2. **配置模型通道**：内网模型设置 `SPRING_PROFILES_ACTIVE=newland`、`NEWLAND_BASE_URL`、`NEWLAND_AUTH_TOKEN`；无密钥验收可使用 `local`，此时为 Mock 模型，不代表真实模型可用。需要多通道路由与管理界面热更新时，在 `.env.docker` 设置 `AGENT_MODEL_ROUTING_ENABLED=true` 并注入 `ZHIPU_API_KEY` 等密钥；`AGENT_MODEL_ROUTING_CONFIG_FILE` 必须位于 `model-config` 卷挂载目录（默认 `/app/data/model-config/model-config.json`）。启动后由管理员在「模型管理」录入智谱、Kimi、MiniMax 等同协议 OpenAI 兼容端点。
3. **配置服务间内部凭证**：`rdmp` 与 `runtime` 读取 `RDMP_INTERNAL_TOKEN`，`graph` 读取 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN`，两处值必须完全一致（compose 已把 `RDMP_INTERNAL_TOKEN` 同时注入 rdmp/runtime）。未设置/留空时 Compose 会使用仅限本地演示的默认值 `dev-internal-token-local-only`，**生产必须显式替换为足够长的随机值**；否则启动日志会持续告警，Agent 对话工具调用会收到 `1013`。不要把真实凭证提交到仓库或写入前端配置。同一凭证亦为 app 全局技能维护通道（`/api/v1/admin/skills/**` 的 `X-Internal-Token`，Principal.role=`INTERNAL`）与 app 侧 Bearer 校验依赖（app 经 rdmp `GET /api/v1/auth/me` 校验，rdmp 不可达时默认拒绝）提供对齐基准。
4. **确认端口与暴露面**：默认只应通过前端 `8088` 和网关 `8080` 对用户提供访问。MySQL `13306`、Redis `16379` 及五后端端口如无外部运维需求，应通过防火墙或安全组限制来源 IP；不要把数据库和 Redis 暴露到公网。
5. **检查宿主机资源**：建议至少 4 vCPU、8 GB 内存、50 GB 可用磁盘；镜像构建阶段建议额外预留 10 GB。生产环境按实际并发和数据量调整 JVM `JAVA_OPTS`、MySQL 与 Docker 日志限额。
6. **确认数据盘与备份**：确认 Docker 数据目录所在磁盘有足够空间，并已制定 MySQL 备份、恢复演练和保留周期；命名卷不等于备份。
7. **校验配置后启动**：

```bash
docker compose --env-file .env.docker config --quiet
sh scripts/docker-up.sh --no-build
# PowerShell：powershell -ExecutionPolicy Bypass -File scripts/docker-up.ps1 -NoBuild
```

首次上线或代码有更新时去掉 `--no-build`，让脚本先构建镜像。

### 14.2 每日/每次发布巡检

```bash
# 八服务应全部为 running/healthy
docker compose --env-file .env.docker ps

# 五个后端健康端点（端口按 .env.docker 调整）
for port in 8080 8081 8082 8084 8085; do
  printf '%s ' "$port"
  curl -fsS "http://127.0.0.1:$port/actuator/health" || echo " HEALTH_FAILED"
  echo
done

# 前端与经 Nginx 的网关代理
curl -fsS -o /dev/null -w 'web=%{http_code}\n' http://127.0.0.1:8088/
curl -fsS -o /dev/null -w 'gateway_via_web=%{http_code}\n' \
  http://127.0.0.1:8088/api/agent/actuator/health

# MySQL、Redis 存活与认证
docker compose --env-file .env.docker exec -T mysql \
  sh -c 'mysqladmin ping -uroot -p"$MYSQL_ROOT_PASSWORD" --silent'
docker compose --env-file .env.docker exec -T redis \
  sh -c 'redis-cli -a "$REDIS_PASSWORD" --no-auth-warning ping'

# 磁盘与 Docker 资源
docker system df
```

业务验收还应通过前端登录后打开需求列表和字典页；健康检查 UP 不能替代登录、数据库读写和模型链路验证。`local`/Mock 环境只能验证基础对话链路，真实模型发布后应另行发送一条测试对话。

### 14.3 重点日志

```bash
# 最近 200 行并持续跟踪单个服务
sh scripts/docker-logs.sh rdmp --tail 200
sh scripts/docker-logs.sh app runtime --tail 200

# 只看最近日志后退出
sh scripts/docker-logs.sh gateway --tail 100 --no-follow

# PowerShell 对应写法
# powershell -ExecutionPolicy Bypass -File scripts/docker-logs.ps1 -Service rdmp -Tail 200
# powershell -ExecutionPolicy Bypass -File scripts/docker-logs.ps1 -Service gateway -Tail 100 -NoFollow
```

重点检索：`UnknownHost`、`Access denied`、`WRONGPASS`、`Connection refused`、`OutOfMemoryError`、`APPLICATION FAILED`、`Sandbox`、`Deadlock`、`Too many connections`。网关的 `gateway.route` 日志可用于确认实际路由、上游、HTTP 状态和耗时。

## 15. 备份与恢复

### 15.1 备份范围

| 数据 | 卷/来源 | 建议 |
| --- | --- | --- |
| 需求、用户、会话等业务数据 | `mysql-data` | **必须每日逻辑备份并定期恢复演练** |
| Redis AOF、会话/状态缓存 | `redis-data` | 可按缓存对待；若依赖持久会话或分布式状态，应一并备份 |
| Graph 检查点 | `graph-checkpoints` | 建议随发布和备份周期归档 |
| A2A 任务与工作区 | `runtime-a2a-tasks`、`runtime-workspace`、`app-workspace` | 按业务保留要求备份；临时工作区可设置较短保留期 |
| 容器日志 | `app-logs`、`runtime-logs`、`graph-logs` | 按需采集到日志中心；不作为业务备份 |
| 部署配置 | `.env.docker`、Compose override、初始化/升级 SQL | 加密备份；`.env.docker` 含真实密钥，禁止提交 Git 或明文发群 |

### 15.2 MySQL 逻辑备份

以下命令在 MySQL 容器内生成带时间戳的 dump，再复制到宿主机 `backups/`。这样可避免 Windows PowerShell 5.1 的 `>` 重定向改变文件编码。

```bash
mkdir -p backups
STAMP=$(date +%Y%m%d-%H%M%S)
FILE="rdmpdb-${STAMP}.sql.gz"

docker compose --env-file .env.docker exec -T mysql sh -c \
  'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --quick --routines --triggers --events --default-character-set=utf8mb4 --databases rdmpdb' \
  | gzip > "backups/${FILE}"

# 校验压缩包完整性并记录文件
gzip -t "backups/${FILE}" && ls -lh "backups/${FILE}"
```

PowerShell 不直接支持上述 Bash 管道时，可在 Git Bash 中执行；或先在容器内落盘再复制：

```powershell
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
docker compose --env-file .env.docker exec -T mysql sh -c `
  "mysqldump -uroot -p`"`$MYSQL_ROOT_PASSWORD`" --single-transaction --quick --routines --triggers --events --default-character-set=utf8mb4 --databases rdmpdb > /tmp/rdmpdb-$stamp.sql"
docker cp "echannel-agent-mysql:/tmp/rdmpdb-$stamp.sql" "backups\rdmpdb-$stamp.sql"
docker compose --env-file .env.docker exec -T mysql rm -f "/tmp/rdmpdb-$stamp.sql"
```

建议至少保留最近 7 天每日备份和最近 4 周每周备份，并按组织要求把备份复制到异机或对象存储。

### 15.2.1 Redis 中的会话与长期画像

Redis AOF/RDB 备份覆盖会话、Harness 分布式状态和 `nxch:agent:user-profile:*` 画像 key。若组织要求画像可备份恢复，应把 `/data` 所在 `redis-data` 卷纳入快照或在低峰执行 `BGSAVE` 后归档 RDB/AOF；备份文件同样包含用户工作背景，必须按敏感数据加密保存和限制访问。恢复 Redis 备份会整体覆盖恢复时点之后的会话、状态和画像变更，不能只恢复单个画像 key。

### 15.3 恢复 MySQL

**恢复会覆盖现有业务数据，必须先确认目标环境并做一次当前库备份。**

```bash
# 1. 停止写入方，避免恢复过程中继续产生数据
docker compose --env-file .env.docker stop gateway app runtime graph rdmp

# 2. 解压并恢复（文件路径按实际备份替换）
gunzip -c backups/rdmpdb-YYYYMMDD-HHMMSS.sql.gz | \
  docker compose --env-file .env.docker exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4'

# 3. 重新启动后端并检查健康与业务页面
docker compose --env-file .env.docker start rdmp app runtime graph gateway
```

若备份是容器内导出的未压缩 SQL，也可先 `docker cp` 到 `/tmp/restore.sql`，再在容器内执行 `mysql --default-character-set=utf8mb4 < /tmp/restore.sql`，完成后删除临时文件。恢复后重点核对用户能否登录、需求总数、中文字段和字典数据。

### 15.4 备份运行目录卷

以 graph 检查点为例，将命名卷打包到当前目录：

```bash
docker run --rm \
  -v echannel-agent_graph-checkpoints:/data:ro \
  -v "$PWD/backups":/backup \
  alpine:3.20 \
  tar czf "/backup/graph-checkpoints-$(date +%Y%m%d-%H%M%S).tar.gz" -C /data .
```

恢复卷时先停止对应服务，再用临时容器把备份解压到空卷；**不要向正在写入的卷直接覆盖恢复**。其他卷只需替换卷名和挂载目标。Windows Git Bash 下如遇 `/data` 被改写为 `C:/Program Files/Git/data`，在命令前设置 `MSYS_NO_PATHCONV=1`。

## 16. 升级回滚与配置变更

### 16.1 标准升级流程

1. 阅读本次变更说明和 SQL 升级脚本，确认是否有不兼容的数据库、配置或前端构建变量变化。
2. 备份 MySQL 和必要的运行目录；记录当前镜像 tag 与 `git` 提交号。
3. 拉取/切换到目标版本，检查 `.env.docker` 是否需要增加新变量。
4. 如存在已有库增量 SQL，按脚本说明先备份、再手工执行；`/docker-entrypoint-initdb.d` 不会对已有数据卷重复执行。
5. 构建并滚动重建服务。数据面优先：

```bash
docker compose --env-file .env.docker build rdmp graph runtime app gateway web
docker compose --env-file .env.docker up -d \
  mysql redis rdmp runtime graph app gateway web
sh scripts/docker-ps.sh
```

6. 按第 14 节检查健康、登录、需求读写、字典和一条 Mock/真实模型对话。

建议为每次发布设置唯一 `IMAGE_TAG`（如日期或提交号），避免多个环境都使用 `dev` 后无法辨认版本：

```bash
IMAGE_TAG=20270102-01 docker compose --env-file .env.docker build
IMAGE_TAG=20270102-01 docker compose --env-file .env.docker up -d
```

### 16.2 回滚

- **应用回滚**：切回上一版本代码或把 `IMAGE_TAG` 改为上一版本，重新执行 `up -d`。若旧镜像仍在本机，可直接指定旧 tag，无需重新构建。
- **前端回滚**：恢复上一 web 镜像并重建 web 容器；前端静态文件与后端接口版本需兼容。
- **数据库回滚**：优先使用备份恢复，不要假设新增列/表可以直接反向删除。若本次 SQL 明确提供可逆脚本，可按其说明执行；回滚前再次备份当前库。
- **配置回滚**：保留每次发布的 `.env.docker` 加密副本，恢复旧值后重建相关容器。仅修改 `.env.docker` 不会自动更新已运行容器，必须对相关服务执行 `up -d`。
- **模型路由灰度与回滚**：先保持 `AGENT_MODEL_ROUTING_ENABLED=false` 用原单通道完成发布；测试环境再置 `true`，在「模型管理」录入智谱、Kimi 或 MiniMax 配置并核对视觉/推理/轻量/降级命中。异常时可在界面停用新增条目，或将 `AGENT_MODEL_ROUTING_ENABLED` 改回 `false` 后执行 `docker compose --env-file .env.docker up -d app runtime`，即回到 `agent.model.provider` 单通道装配；`model-config` 卷保留不影响回滚。

### 16.3 修改密码或端口

- 修改 MySQL/Redis 密码后，已有 MySQL 数据卷中的账号密码不会因环境变量变化自动更新。需先在数据库内修改账号，再同步 `.env.docker` 并重建 rdmp/app/runtime；Redis 密码则在重建后立即生效。
- 修改 `MYSQL_DATABASE` 不会迁移已有数据；已有库应保持原名或手工迁移。
- 修改 `VITE_*` 后必须重新构建 web 镜像；仅重启 Nginx 容器不会重新编译前端。
- 修改端口后，防火墙、访问地址、前端 API 同源代理和外部回调地址需同步调整。容器间 URL 仍使用服务名，不要把容器内地址改成宿主机映射端口。

## 17. 日志、磁盘与安全

### 17.1 日志与磁盘

Compose 当前未配置统一的容器日志大小上限。长期运行时建议在 `/etc/docker/daemon.json` 配置 Docker daemon 日志轮转后重启 Docker，或在 Compose 各服务下增加 `logging` 配置：

```json
{
  "log-driver": "json-file",
  "log-opts": {
    "max-size": "100m",
    "max-file": "3"
  }
}
```

修改 daemon 配置会影响该 Docker 主机上的全部容器，需在维护窗口执行。命名卷中的 `/app/logs` 也应纳入日志采集与清理策略。磁盘使用率超过 80% 时及时清理无用镜像和构建缓存：

```bash
docker system df
docker image prune -f
docker builder prune -f
```

**不要执行 `docker system prune -a --volumes`**：它可能删除未被当前容器使用但仍需保留的数据卷和镜像。

### 17.2 安全基线

- `.env.docker`、数据库 dump、备份目录和 Maven `settings.xml` 均含敏感信息，应限制文件权限、加密保存，不得提交 Git。
- 生产环境不要使用样例中的 `ChangeMe_*` 密码，不要把 MySQL/Redis 端口暴露到公网。
- 仅在隔离测试环境按需启用 `docker-compose.sandbox.yml`；Docker socket 等同宿主机高权限。
- 定期更新基础镜像和依赖，并重新执行漏洞扫描；不要在未评估兼容性时直接升级 MySQL 大版本。
- rdmp 内置账号首次登录后应立即修改初始密码；人员离职或泄露令牌后及时停用账号、轮换内部 token 和模型密钥。

## 18. 故障应急处置

### 18.1 服务起不来或反复重启

```bash
docker compose --env-file .env.docker ps -a
docker compose --env-file .env.docker logs --tail=200 <服务名>
docker inspect --format '{{json .State.Health}}' echannel-agent-<服务名>
```

按依赖顺序排查：`mysql → rdmp`、`redis → app/runtime`、`rdmp/runtime/graph → gateway → web`。修改配置后使用 `up -d --force-recreate <服务名>` 确保容器重建；不要只执行 `restart` 来让新环境变量生效。

### 18.2 端口冲突

现象为 `bind: Only one usage of each socket address`。使用 `netstat -ano | findstr :<端口>`（Windows）或 `ss -lntp | grep :<端口>`（Linux）定位占用进程，然后修改 `.env.docker` 中对应 `*_HOST_PORT` 并重新 `up`。不要为规避冲突停止宿主机上不明用途的 MySQL/Redis/Java 进程。

### 18.3 MySQL 无法连接或中文乱码

- 确认 mysql 为 healthy，rdmp 的 `RDMP_DB_URL` 主机为 `mysql:3306`，且 `MYSQL_PASSWORD` 与 `RDMP_DB_PASSWORD` 一致。
- 若数据卷曾用另一组密码初始化，修改环境变量不会重置库内账号。确认数据可弃后才可 `down -v` 重建；否则按 16.3 在库内修改账号。
- 全新初始化应使用 UTF-8 SQL；可用 `HEX(display_name)` 检查“管理员”是否为 `E7AEA1E79086E59198`。若旧卷已发生双重编码，不能靠修改客户端字符集修复存量数据，需备份后转码或重新初始化。
- `01_schema.sql` 等只在空卷首启执行；已有库升级必须手工运行增量 SQL。

### 18.4 Redis 认证或连接失败

确认 `.env.docker` 中 `REDIS_PASSWORD` 未被截断，app/runtime 与 redis 使用同一值。修改密码后需重建 app/runtime。仅看到健康检查失败时，可进入 redis 容器用 `redis-cli -a "$REDIS_PASSWORD" --no-auth-warning ping` 复核；匿名访问返回 `NOAUTH`、错误密码返回 `WRONGPASS` 均属预期拒绝。

### 18.5 前端可打开但 API 失败

1. 直接访问 gateway 健康端点，确认 gateway 与上游服务健康。
2. 检查浏览器请求是否为同源 `/api/...`，以及 Nginx 容器日志和 gateway `route` 日志中的实际状态。
3. 若仅 rdmp 接口 401/403，先重新登录；首次登录被要求改密时，先完成修改。内部工具调用还需核对 `X-Internal-Token` 配置：
   - 浏览器页面正常但 Agent 对话提示“暂时查不到需求/未登录或登录态已失效”时，先看 `rdmp`、`runtime`、`graph` 启动日志是否有“内部服务凭证未配置”告警或 `auth.reject ... 内部服务凭证不匹配/未启用` 日志；**重新登录网页不能修复服务间凭证不一致**。
   - 在 `.env.docker` 中设置相同的 `RDMP_INTERNAL_TOKEN` 与 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN`，按 `rdmp` → `runtime`、`graph` 顺序重启（`docker compose --env-file .env.docker up -d --force-recreate rdmp runtime graph`）。
   - 验证：`RDMP_INTERNAL_TOKEN=<同一凭证> bash scripts/smoke-rdmp.sh`（仅做只读冒烟，不写入需求；支持 `RDMP_BASE_URL` 覆盖）。无凭证返回 `1013`、错误凭证被拒绝、有效凭证查询成功。
   - 错误码处理：`1013` 核对三处内部凭证是否一致（或确认当前用户会话是否失效）；`1015` 由管理员处理需要改密的身份；`1016` 调整角色或审批人配置。若为启动告警，日志只显示配置项名称，不会输出凭证值。
4. 若 SSE 长时间无输出，确认 `deploy/nginx/default.conf` 保留 `proxy_buffering off`、HTTP/1.1 和 300 秒读超时；同时检查 app/runtime 模型通道和沙箱状态。

### 18.6 磁盘写满或工作区无权限

- 执行 `docker system df`，清理无用构建缓存和悬空镜像，并按 17.1 处理日志。
- 若 app/runtime/graph 报 `/app/data` 或 `/app/logs` 权限拒绝，确认使用的是本仓库当前 Dockerfile 构建的镜像；镜像已预创建并 chown 数据目录。
- 不要为绕过权限直接 `chmod 777` 或默认以 root 运行。可重建服务镜像并用新空卷验证；旧卷若属主异常，应在维护窗口按实际 uid/gid 修复并先备份。

### 18.7 紧急停止与数据安全

```bash
# 停止全部容器，保留所有卷
sh scripts/docker-down.sh
# PowerShell：powershell -ExecutionPolicy Bypass -File scripts/docker-down.ps1

# 仅在确认要销毁全部本地数据时执行；会再次要求输入 yes
sh scripts/docker-down.sh --volumes
```

`down -v` 会删除 MySQL、Redis 和运行目录的全部命名卷，操作前必须完成备份并确认环境。数据库异常时优先停止 gateway/app 等写入方并保留现场日志，不要立即删卷或重建 MySQL。
