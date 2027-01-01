# Design

## Context

仓库是 Java 21 / Maven 多模块工程，根 `pom.xml` 聚合 `common`、`core`、`app`、`rdmp`、`gateway`、`graph`、`runtime`。其中五个模块有 Spring Boot 主类和可执行产物：

| 服务 | 容器端口 | 宿主默认端口 | 可执行 jar / 产物 | 关键依赖 |
| --- | ---: | ---: | --- | --- |
| `gateway` | 8080 | 8080（可配） | `echannel-agent-gateway.jar` | 上游四服务 |
| `app` | 8081 | 8081（可配） | `echannel-agent.jar` | 模型、Redis、RDMP、runtime/graph |
| `runtime` | 8082 | 8082（可配） | `echannel-agent-runtime-exec.jar` | 模型、Redis、RDMP、A2A/工作区、可选沙箱 |
| `rdmp` | 8084 | 8084（可配） | `echannel-agent-rdmp.jar` | MySQL `rdmpdb` |
| `graph` | 8085 | 8085（可配） | `echannel-agent-graph.jar` | runtime、RDMP、checkpoint 目录 |
| `mysql` | 3306 | **13306**（可配） | MySQL 8 官方镜像 | `scripts/mysql/*.sql` |
| `redis` | 6379 | **16379**（可配） | Redis 7 官方镜像 | 密码 + AOF/RDB |
| `web` | 80（Nginx） | **8088**（可配） | Vue 静态产物 | `gateway:8080` |

现有根 `Dockerfile` 只把 app 复制成 `/app/app.jar`，依赖预取仅列出 `common/core/app`；默认 compose、`.dockerignore`、环境样例和运维脚本均缺失。前端已有 `VITE_API_BASE`/`VITE_GATEWAY_URL`/`VITE_WORKFLOW_WRITE_PATH` 构建期变量，开发服务器把 `/api` 代理到 `localhost:8080`，生产注释明确由 Nginx 反代。

用户最初选择“仅后端五服务”，随后明确要求**补充 MySQL + Redis + 前端全量 Docker 脚本**，并确认：中间件使用内置容器且宿主端口避让本机实例（本机 3306/6379 已被 mysqld/redis-server 占用）；前端采用 Nginx 生产镜像。

## Goals / Non-Goals

**Goals:**

- 五个可启动后端服务各有清晰、可独立构建的 Dockerfile。
- 一条 `docker compose up -d --build` 启动八个服务，完成 MySQL 首次建库建表、Redis 认证、后端互通和前端访问。
- 容器内统一使用服务名寻址；宿主机端口冲突可通过 `.env` 调整，不要求停掉本机现有 MySQL/Redis。
- 所有密码、模型密钥和环境差异通过 `.env` / shell 环境注入，真实密钥不入库、不进入镜像。
- 为 Windows PowerShell 与 POSIX shell 提供一致的构建、启动、状态、日志、停止入口。
- 数据卷覆盖 MySQL、Redis 与运行目录；普通停止保留数据，显式清理才删除。
- runtime 沙箱默认安全：不挂宿主 Docker socket，不运行 privileged。

**Non-Goals:**

- 不编排 Ollama、模型代理或其他模型服务；模型通道仍由外部提供，Mock 可用于无密钥演示。
- 不生成 Kubernetes Helm/Kustomize、CI/CD 流水线、镜像仓库推送或生产发布审批流。
- 不改造业务 REST/A2A/AG-UI 契约、数据库 schema 或现有本地 `scripts/demo-up.*` 启动方式。
- 不实现 Docker-out-of-Docker 沙箱镜像本身；只处理 runtime 容器与宿主 Docker daemon 的连接策略。
- 不提供 Vite 热更新开发容器（如后续需要，可另加 dev override，不在本次默认范围）。

## Decisions

### D1：后端采用“根上下文 + 每模块 Dockerfile”

每个 Dockerfile 放在对应模块根目录，例如 `echannel-agent-runtime/Dockerfile`，构建上下文固定为仓库根：

```bash
docker build -f echannel-agent-runtime/Dockerfile -t echannel-agent-runtime:dev .
```

Dockerfile 先复制根 `pom.xml` 和全部模块 `pom.xml` 以利用 Maven 依赖缓存，再复制源码执行 reactor 打包。统一根上下文可解析 `common`、`core`、`runtime` 等内部 SNAPSHOT 依赖。

备选：子模块作为 context 会看不到兄弟模块；单一根 Dockerfile + build arg 则混淆 jar 路径与模块职责。

### D2：后端构建 JDK 21、运行 JRE 21、非 root

构建阶段 `maven:3.9-eclipse-temurin-21`，运行阶段 `eclipse-temurin:21-jre-jammy`（或私服等价镜像）。设置 `TZ=Asia/Shanghai`、`JAVA_OPTS`/`JAVA_TOOL_OPTIONS`、`-XX:MaxRAMPercentage=75`，创建固定 uid/gid 非 root 用户与 `/app/data`、`/app/logs` 可写目录。

健康检查需要 `curl`，在运行层安装并清理 apt 缓存。runtime 的 Docker CLI 仅在沙箱 override 需要时通过 `ARG INSTALL_DOCKER_CLI=true` 安装，避免默认镜像增大。

### D3：compose 固定八服务，容器内服务名寻址

根 `docker-compose.yml` 服务名固定为 `mysql`、`redis`、`gateway`、`app`、`runtime`、`rdmp`、`graph`、`web`。关键默认值：

- `GATEWAY_ROUTE_AGENT_URI=http://app:8081`
- `GATEWAY_ROUTE_RUNTIME_URI=http://runtime:8082`
- `GATEWAY_ROUTE_GRAPH_URI=http://graph:8085`
- `GATEWAY_ROUTE_RDMP_URI=http://rdmp:8084`
- `RDMP_BASE_URL=http://rdmp:8084`、`RDMP_URL=http://rdmp:8084`
- `A2A_RUNTIME_URL=http://runtime:8082`、`A2A_GRAPH_URL=http://graph:8085`
- `RDMP_DB_URL=jdbc:mysql://mysql:3306/rdmpdb?...`
- `REDIS_HOST=redis`、`REDIS_PORT=6379`
- Nginx 使用 Docker DNS `127.0.0.11` 与变量上游 `gateway:8080`，以 `$request_uri` 原样转发 `/api/...`，避免 gateway 未启动时 Nginx 因静态解析失败退出。

后端容器内端口保持 8080/8081/8082/8084/8085 不变；宿主映射可用 `GATEWAY_HOST_PORT`、`APP_HOST_PORT`、`RUNTIME_HOST_PORT`、`RDMP_HOST_PORT`、`GRAPH_HOST_PORT` 覆盖。若宿主端口改变，仅影响宿主机直连，不影响容器间 URL。

### D4：MySQL 8 内置、自动初始化、宿主 13306

使用 `mysql:8.x`，设置：

- `MYSQL_DATABASE=${MYSQL_DATABASE:-rdmpdb}`
- `MYSQL_ROOT_PASSWORD=${MYSQL_ROOT_PASSWORD:?...}`（必填，避免空密码）
- 可选 `MYSQL_USER`/`MYSQL_PASSWORD` 业务账号；若创建，rdmp 默认使用该账号而非 root
- `command: --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci`
- 命名卷 `mysql-data:/var/lib/mysql`
- 只读挂载 `./scripts/mysql:/docker-entrypoint-initdb.d:ro`
- 端口 `"${MYSQL_HOST_PORT:-13306}:3306"`
- 健康检查 `mysqladmin ping -h 127.0.0.1 -uroot -p$$MYSQL_ROOT_PASSWORD`

MySQL 官方镜像按文件名字母序执行初始化脚本，现有 `01_schema.sql`～`04_*.sql` 顺序正确。需确认脚本开头/内部是否包含 `USE rdmpdb`；若没有，实施时在挂载目录增加一个仅用于容器初始化的 `00-create-db-use.sql`（或通过 entrypoint 包装），确保后续脚本落在 `rdmpdb`，但不修改既有业务 schema 脚本。该辅助文件应放在 `deploy/mysql/init/` 并与 `scripts/mysql/*.sql` 一起挂载，避免污染开发用脚本目录。

`rdmp` 通过 `depends_on: mysql: condition: service_healthy` 控制启动顺序；但 Hikari 仍保留现有懒连接/失败超时配置，MySQL 后续重启时 rdmp 不应因启动期一次连接失败而退出。

### D5：Redis 7 内置、密码同源、宿主 16379

使用 `redis:7-alpine`，启动命令通过环境变量展开密码：

```yaml
command: ["sh", "-c", "redis-server --appendonly yes --requirepass \"$$REDIS_PASSWORD\""]
```

- 命名卷 `redis-data:/data`
- 端口 `"${REDIS_HOST_PORT:-16379}:6379"`
- 健康检查使用 `redis-cli -a "$$REDIS_PASSWORD" ping`，并避免密码出现在 compose 日志之外的镜像层
- app/runtime 的 `REDIS_PASSWORD=${REDIS_PASSWORD:?...}` 与 redis 服务共用同一变量

注意：现有 `config/redis.yml` 对密码写了非空本地默认值。compose 显式注入 `REDIS_PASSWORD` 后以环境值为准，不需要修改 Java 配置。若选择空密码仅用于临时演示，必须显式设置 `REDIS_PASSWORD=` 并评估 Redis 暴露面；默认样例使用非空占位值。

### D6：前端多阶段构建 + Nginx 同源反代

新增 `echannel-agent-web/Dockerfile`：

1. `node:22-alpine`（或与本机一致的 Node 20/22 LTS）执行 `npm ci`，复制源码后 `npm run build`。
2. `nginx:1.27-alpine` 复制 `dist/` 与 `deploy/nginx/default.conf`。
3. Nginx 监听 80，配置 SPA history fallback：`try_files $uri $uri/ /index.html`。
4. `location /api/ { set $gateway_upstream gateway:8080; proxy_pass http://$gateway_upstream$request_uri; ... }`。变量上游配合 `resolver 127.0.0.11` 延迟解析；`$request_uri` 保留完整 `/api/...` 与查询字符串，不能加尾部 `/` 导致 `/api` 被剥离，也不能让变量 `proxy_pass` 附带改写后的 URI。
5. SSE/AG-UI/长连接需要 `proxy_http_version 1.1`、`proxy_set_header Connection ""`、关闭 `proxy_buffering`、放宽 `proxy_read_timeout`（至少 210s，对话场景建议 300s），并传递 `X-User-Id`、`traceId` 等现有头。
6. 构建参数 `VITE_API_BASE`、`VITE_GATEWAY_URL`、`VITE_WORKFLOW_WRITE_PATH` 以 `ARG` 传入并在 `npm run build` 前转为环境变量；默认保持空网关 URL 和 `/api/agent/api/v1`。

宿主访问 `http://localhost:${WEB_HTTP_PORT:-8088}`。前端容器不需要映射 5173，也不挂载源码。

### D7：环境变量与密钥分离

新增 `.env.docker.example`，至少包含：

```dotenv
# 通用
SPRING_PROFILES_ACTIVE=local
TZ=Asia/Shanghai
# 端口
WEB_HTTP_PORT=8088
MYSQL_HOST_PORT=13306
REDIS_HOST_PORT=16379
# MySQL
MYSQL_DATABASE=rdmpdb
MYSQL_ROOT_PASSWORD=change-me-root
MYSQL_USER=rdmp
MYSQL_PASSWORD=change-me-rdmp
# Redis
REDIS_PASSWORD=change-me-redis
# 模型（local=Mock；newland 需 NEWLAND_AUTH_TOKEN）
NEWLAND_AUTH_TOKEN=
DASHSCOPE_API_KEY=
AGNES_API_KEY=
# 运行时
AGENT_HARNESS_SANDBOX_ENABLED=false
AGENT_HARNESS_DISTRIBUTED_ENABLED=false
# JVM
JAVA_OPTS=-XX:MaxRAMPercentage=75
```

实施时让脚本默认使用根目录 `.env.docker`（`--env-file`），并由 compose 对必填密码使用 `${VAR:?message}`，防止空密码启动。`.env`、`.env.docker`、`.env.local` 均忽略，保留 `!.env.docker.example`。

`SPRING_PROFILES_ACTIVE=local` 时需确认各服务 profile 行为：app/runtime 的 `local` profile 是否存在以及是否使用内存会话；若 local 不会启用 Redis，则 compose 仍启动 Redis 但不强制 app/runtime 依赖其健康。若希望全量验证 Redis，可在 `.env.docker` 显式设置 `AGENT_SESSION_STORE=redis`（需核对是否已有对应占位；没有则通过 `SPRING_DATA_REDIS_*` 或新增环境映射，不臆造配置键）。`newland`/`prod` 按现有 profile 语义使用外部模型和 Redis。

### D8：健康检查与启动顺序

- 五后端：`curl -fsS http://localhost:<port>/actuator/health`，`start_period: 60s`，重试覆盖 Maven 构建后的首次启动。
- mysql：`mysqladmin ping`；redis：`redis-cli ping`；web：`wget -qO- http://localhost/` 或 nginx 镜像可用的 HTTP 检查。
- `rdmp depends_on mysql service_healthy`；gateway 可在 app/runtime/graph/rdmp 之后启动，但不强制所有后端 healthy 才启动（避免单个非关键依赖阻塞整个栈）。
- `web depends_on gateway`（可要求 service_started）。
- 脚本等待 `docker compose ps` 中目标服务 healthy，超时后打印 `docker compose ps` 与相关日志并返回非零；不能仅凭容器 running 宣称成功。

Actuator 健康不等于业务链路完整：rdmp 数据源懒连接，需再用只读需求接口或日志验证 MySQL；模型通道也需单独验证。

### D9：运行数据分卷

默认命名卷：

- `mysql-data` → `/var/lib/mysql`
- `redis-data` → `/data`
- `graph-checkpoints` → `/app/data/graph-checkpoints`
- `runtime-a2a-tasks` → `/app/data/a2a-tasks`
- `runtime-workspace` → `/app/data/workspace`，通过 `AGENTSCOPE_WORKSPACE=/app/data/workspace` 覆盖
- 可选 `app-logs`、`runtime-logs` → `/app/logs`

graph checkpoint folder 需通过 `GRAPH_CHECKPOINT_FOLDER=/app/data/graph-checkpoints` 注入（Spring relaxed binding 对应 `graph.checkpoint.folder`）；若现有配置未使用环境占位，环境变量仍可覆盖 Spring 属性，无需改 yml。普通 `down` 不删卷；`down -v` 会同时删除数据库，脚本必须二次确认或要求显式参数。

### D10：沙箱独立 override

新增 `docker-compose.sandbox.yml`，仅显式合并时为 `app`（内嵌 runtime）与 `runtime`（独立 A2A 运行时）挂载 `/var/run/docker.sock` 并设置 `AGENT_HARNESS_SANDBOX_ENABLED=true`。默认 compose 对两个服务均显式注入 `false` 且不 privileged、不挂 socket；`app` 使用独立 `app-workspace` 命名卷承载 `/app/data/workspace`，镜像预创建并 chown 该目录。文档说明：开启后 daemon 不可达会拒绝工具执行且不回退宿主 shell；socket 等同于高权限，仅限隔离环境。

### D11：脚本薄封装

新增 PowerShell 与 POSIX 脚本：

- `docker-build.*`：`docker compose build [service...]`
- `docker-up.*`：检查 Docker/compose/env，构建启动并等待健康，输出 `http://localhost:8088`、gateway 与中间件宿主端口
- `docker-down.*`：默认保留卷；`-Volumes`/`--volumes` 才删除
- `docker-logs.*` / `docker-ps.*`：日志与状态

脚本不重新实现 Maven/npm 构建，不修改数据库脚本。现有 `demo-up.*` 保留给本机进程开发。

## Risks / Trade-offs

- [本机 3306/6379 已被占用] → 默认宿主映射改为 13306/16379；容器间仍用 3306/6379。若 13306/16379 也被占用，可通过 `.env` 改端口；脚本启动前用 compose 配置与 Docker 错误提示定位。
- [MySQL 初始化脚本没有 `USE rdmpdb` 或不可重复执行] → 实施前逐文件核对，必要时增加 `00-use-database.sql` 辅助初始化；只在空数据卷首启执行，已有库升级仍走手工 SQL，不依赖容器初始化做迁移。
- [首次启动 MySQL 较慢导致 rdmp 连接失败] → healthcheck + `depends_on service_healthy`，并保留 Hikari 懒连接；若 rdmp 已启动但首次请求失败，文档给出重启 rdmp/检查日志步骤。
- [Redis 密码含 `$`、`#`、`!` 等特殊字符导致 compose/ shell 展开不一致] → `.env` 使用 compose 字面量规则，YAML 中用 `$$` 转义容器内 shell 变量；脚本不 source `.env.docker` 到 PowerShell 环境，而统一交给 `--env-file`，避免 `Newland#$10086` 被 PowerShell 当注释/变量。
- [Maven/npm 依赖在容器网络或私服不可达] → 支持挂载 Maven `settings.xml`/缓存与 npm registry 构建参数；文档说明 VPN/私服前置，不把凭据写入镜像。
- [前端在途未提交修改被误纳入或覆盖] → Docker 构建只读工作区当前源码，不执行 git 操作；实施与验证时不编辑前端业务源码，只新增 Dockerfile/Nginx 配置。
- [Nginx 反代路径错误导致 `/api` 404 或 SSE 缓冲] → 使用不带尾缀的 `proxy_pass` 保留完整 URI，关闭 `proxy_buffering` 并设置长读超时；用实际 `/api/agent` 与 `/api/runtime` 请求验证。
- [runtime socket 高权限] → 默认不挂载，override 显式启用并警示。
- [Actuator healthy 但 MySQL/模型业务不可用] → 文档增加只读接口/日志验证，不把健康检查等同于完整业务验收。
- [down -v 误删数据库] → 普通 down 保留卷，清理脚本显式确认并列出将删除的卷。

## Migration Plan

1. 新增 `.dockerignore`、环境样例、Nginx 配置、MySQL 初始化辅助文件与八服务 compose，不修改业务代码。
2. 完成五个后端 Dockerfile 与前端 Dockerfile。
3. 用 `docker compose config` 校验八服务、变量、端口与卷；用 `mvn -DskipTests package`、`npm run build` 分别验证本地产物（若前端在途代码编译失败，如实记录并优先只校验 Docker 构建）。
4. 执行 `docker compose build` 与 `docker compose up -d`，验证 MySQL 首启初始化、Redis 认证、五后端健康、前端首页与经 Nginx 的网关请求。
5. 更新 README/部署文档，说明全量模式、仅后端模式（可用 `docker compose up -d gateway app runtime rdmp graph`）、外部已有中间件时的覆盖方式、端口冲突和旧根 Dockerfile 迁移。
6. 回滚：停止 compose 容器并保留卷；删除新增部署文件即可回到本地 jar/本机 MySQL/Redis 开发方式。未修改数据库 schema，无需数据回滚。

## Open Questions

- 团队生产环境是否已有固定镜像仓库、基础镜像白名单和推送流程？本次只生成本地镜像名，不阻塞构建文件与 compose。
- 生产是否使用独立 MySQL 业务账号而非 root？样例默认创建 `rdmp` 账号，实施时按现有 SQL 权限要求确认；不影响本地全量演示。
- 生产部署是否要求 runtime 必须启用宿主 Docker 沙箱，还是由平台提供远程隔离沙箱？默认关闭宿主 socket，待环境确认后通过 override 接入。
