# Tasks

## 1. 构建上下文与公共配置

- [x] 1.1 新增根 `.dockerignore`，排除 `target/`、`.git/`、`.idea/`、`node_modules/`、`dist/`、日志、`data/`、`.agentscope/`、`agent-eval-runs/`、`.env*` 与本地密钥；注意前端 Dockerfile 需要在构建阶段重新执行 `npm ci`/`npm run build`，因此忽略 `echannel-agent-web/node_modules` 与 `echannel-agent-web/dist`，但不得排除其 `package-lock.json`、源码和配置。用 `docker build --check` 或构建上下文清单确认 `.env.local`、`dump.rdb`、`logs/` 未发送且必要源码/pom/前端文件未误排除。
- [x] 1.2 新增 `.env.docker.example`，列出五后端 profile、MySQL 数据库/账号/密码、Redis 密码、模型密钥、服务间 URL、JVM、数据目录、沙箱开关，以及 `WEB_HTTP_PORT=8088`、`MYSQL_HOST_PORT=13306`、`REDIS_HOST_PORT=16379`；复制为临时 env 文件后运行 `docker compose --env-file <临时文件> config`，确认无未定义变量警告且样例不含真实密钥。
- [x] 1.3 更新 `.gitignore`，忽略 `.env`、`.env.docker` 等真实部署密钥文件并保留 `.env.docker.example` 可跟踪；用 `git check-ignore -v` 验证忽略与例外规则，同时确认 `deploy/mysql/init/` 下的初始化 SQL 不会被 `data/` 等规则误忽略。

## 2. 五个后端模块 Dockerfile

- [ ] 2.1 为 `echannel-agent-gateway` 新增 Dockerfile：根上下文多阶段 Maven 构建、JRE 21 运行层、非 root 用户、时区、`JAVA_OPTS`、8080 与 `echannel-agent-gateway.jar`；执行 `docker build -f echannel-agent-gateway/Dockerfile -t echannel-agent-gateway:test .`，并检查镜像启动命令与 jar 路径。
- [ ] 2.2 将现有仅 app 的根 Dockerfile 方案迁移为 `echannel-agent-app/Dockerfile`，修正 reactor pom 预取清单并复制 `echannel-agent.jar`、暴露 8081；执行对应镜像构建，确认 app 及其 runtime/core/common 内部依赖均能从 reactor 解析。
- [ ] 2.3 为 `echannel-agent-runtime` 新增 Dockerfile，使用 `echannel-agent-runtime-exec.jar`、暴露 8082、创建 `/app/data/a2a-tasks` 与 `/app/data/workspace` 目录，默认不安装/不配置宿主 Docker socket；执行镜像构建并核对 jar 文件名和数据目录权限。
- [ ] 2.4 为 `echannel-agent-rdmp` 新增 Dockerfile，使用 `echannel-agent-rdmp.jar`、暴露 8084 和外部 MySQL 配置入口；执行镜像构建，确认 MySQL JDBC 驱动与 actuator 位于可执行 jar 中。
- [ ] 2.5 为 `echannel-agent-graph` 新增 Dockerfile，使用 `echannel-agent-graph.jar`、暴露 8085 和 `/app/data/graph-checkpoints` 可写卷目录；执行镜像构建并核对启动产物。
- [x] 2.6 统一五个 Dockerfile 的基础镜像版本、Maven 缓存方式、非 root 运行、健康检查 curl、JVM 容器参数和元数据；对五份文件做静态对比，确认除模块名、jar、端口和必要依赖外无漂移。

## 3. MySQL 与 Redis 容器

- [x] 3.1 新增 MySQL 8 compose 服务：数据库 `rdmpdb`、root/业务账号密码来自 env、utf8mb4、`mysql-data` 命名卷、`13306:3306` 默认端口映射和 `mysqladmin ping` 健康检查；运行 `docker compose config` 核对密码变量、卷、端口与健康检查，再以全新空卷启动 mysql 验证 healthy。
- [x] 3.2 核对 `scripts/mysql/01_schema.sql`～`04_requirement_project_id_nullable.sql` 的库选择与执行顺序；若脚本缺少 `USE rdmpdb`，新增 `deploy/mysql/init/00-use-database.sql` 并以只读挂载把辅助文件和四个脚本按序放入 `/docker-entrypoint-initdb.d`。删除/使用临时空卷启动后查询 `rdmpdb` 表与字典数据，确认四个脚本均执行且未修改既有业务 schema。
- [x] 3.3 验证 MySQL 初始化只在空卷首启执行：首启后写入一条可识别测试数据（或记录现有行数），执行 `docker compose stop mysql`/`start mysql` 与 `down`/`up`（不带 `-v`），确认数据保留且初始化脚本未重复执行。
- [x] 3.4 新增 Redis 7 compose 服务：密码与后端共用 `REDIS_PASSWORD`、AOF 持久化、`redis-data` 命名卷、`16379:6379` 默认端口和带密码的 `redis-cli ping` 健康检查；启动后用正确/错误密码分别执行 ping，确认正确密码返回 PONG、错误密码被拒绝。
- [ ] 3.5 将 rdmp 的 `RDMP_DB_URL/USER/PASSWORD` 默认指向 `mysql:3306`，app/runtime 的 `REDIS_HOST/PORT/PASSWORD` 默认指向 `redis:6379`，并确保 `rdmp depends_on mysql service_healthy`；用 `docker compose config` 检查容器内地址不含 `localhost`，再启动 rdmp/app/runtime 验证连接日志无认证或 UnknownHost 错误。

## 4. 前端镜像与 Nginx 反代

- [ ] 4.1 新增 `echannel-agent-web/Dockerfile`：Node 构建阶段使用 `npm ci` 与 `npm run build`，通过 `ARG` 接收 `VITE_API_BASE`、`VITE_GATEWAY_URL`、`VITE_WORKFLOW_WRITE_PATH`；Nginx 运行阶段只复制 `dist/` 与部署配置。执行 `docker build -f echannel-agent-web/Dockerfile -t echannel-agent-web:test .`，确认构建成功且运行镜像不含 `node_modules`。
- [x] 4.2 新增 `deploy/nginx/default.conf`：监听 80、SPA `try_files`、静态资源缓存、`/api/` 原样转发到 `http://gateway:8080`（`proxy_pass` 不带 URI 尾缀），并配置 SSE/AG-UI 所需 HTTP/1.1、关闭 buffering、传递必要请求头和至少 300s 读超时；用 `nginx -t` 或容器启动验证配置语法。
- [ ] 4.3 在 compose 新增 `web` 服务，映射 `${WEB_HTTP_PORT:-8088}:80`、依赖 gateway、配置首页 HTTP 健康检查；启动后访问 `http://localhost:8088` 验证 Vue 页面与静态资源，再经该地址请求 `/api/agent/...` 只读接口，确认 Nginx → gateway → app 链路与 SSE 响应头正常。
- [ ] 4.4 验证前端构建参数：分别使用默认参数和自定义 `VITE_API_BASE`/`VITE_WORKFLOW_WRITE_PATH=on` 构建，检查产物或运行时行为符合预期；确认未修改前端业务源码，当前在途页面改动只作为构建输入，不被格式化或回滚。

## 5. Compose 全量编排与运行数据

- [x] 5.1 完成根 `docker-compose.yml`，定义 gateway/app/runtime/rdmp/graph/mysql/redis/web 共八个服务的 build、image、端口、环境变量、网络、重启策略、依赖与健康检查；运行 `docker compose config`，确认服务数量、端口（8080/8081/8082/8084/8085/13306/16379/8088）和变量渲染正确。
- [x] 5.2 设置容器内服务寻址：网关四个上游、app 的 RDMP/A2A、graph 的 runtime/RDMP、rdmp→mysql、app/runtime→redis、web→gateway 均使用 compose 服务名；用 `docker compose config` 检查这些默认值不含指向容器自身的 `localhost`。
- [x] 5.3 为 mysql、redis、graph checkpoint、runtime A2A 任务、AgentScope 工作区及可选日志配置命名卷，并通过环境变量把 `A2A_TASK_STORE_DIR`、`AGENTSCOPE_WORKSPACE`、`GRAPH_CHECKPOINT_FOLDER` 指向 `/app/data`；执行 `docker compose config` 核对卷声明与挂载目标一致。
- [ ] 5.4 保留仅启动后端五服务的能力：验证 `docker compose up -d gateway app runtime rdmp graph` 只创建目标服务及其显式依赖（至少 mysql 会因 rdmp 依赖启动），并在文档说明“仅后端”和“全量”命令差异；外部已有 MySQL/Redis 时可通过 env 覆盖主机并停用内置中间件的方式需给出明确操作（可使用单独 override，不得让文档声称改一个 host 就能禁用已定义的 mysql/redis 服务）。
- [x] 5.5 新增 `docker-compose.sandbox.yml`，仅在显式合并时挂载 Docker socket 并开启 `AGENT_HARNESS_SANDBOX_ENABLED=true`；分别运行默认与 override 的 `docker compose config`，验证默认无 socket、无 privileged，override 才有相关配置。

## 6. 跨平台脚本与部署文档

- [ ] 6.1 新增 `scripts/docker-build.ps1` 与 `scripts/docker-build.sh`，支持全部服务或指定服务、标签/环境文件参数，并透传 compose 构建；在 PowerShell 与 Git Bash 中分别以单服务参数执行，确认仓库根路径解析正确、失败时退出码非零。
- [ ] 6.2 新增 `scripts/docker-up.ps1` 与 `scripts/docker-up.sh`，检查 Docker daemon、compose 和 env 文件，默认启动全量八服务并等待健康，输出前端 `http://localhost:8088`、gateway、MySQL/Redis 宿主端口；用实际启动验证，失败时打印状态/日志且不得输出“全部就绪”。
- [ ] 6.3 新增 `scripts/docker-down.ps1` 与 `scripts/docker-down.sh`，默认 `docker compose down` 保留全部卷，仅在显式 `-Volumes`/`--volumes` 或二次确认后执行卷清理；分别用帮助/dry-run 和实际停止验证普通路径不删除 MySQL/Redis 数据。
- [ ] 6.4 增加日志/状态便捷入口（可并入 up/down 脚本参数或新增 `docker-logs.*`/`docker-ps.*`），支持全部服务与单服务；执行一次 `logs --tail` 与 `ps`，确认服务名和参数透传正确。
- [ ] 6.5 新增 `docs/docker-deployment.md` 或在 README 增加 Docker 部署章节，写明八服务端口、MySQL 自动初始化、Redis 密码、模型配置、全量/仅后端/复用外部中间件三种用法、构建/启动/验证/日志/停止/清理、旧根 Dockerfile 迁移、端口冲突处理、SSE 反代验证、沙箱风险和故障排查；按文档逐条核对文件、变量和命令，并实际执行其中的只读校验命令。

## 7. 全栈集成验证

- [ ] 7.1 运行 `mvn -DskipTests package`，确认五个可执行 jar 均生成且 runtime 为 `-exec.jar`；在 `echannel-agent-web` 运行 `npm run build`（或由前端 Docker 构建覆盖），记录当前在途前端代码是否通过类型检查与构建。
- [ ] 7.2 执行 `docker compose build` 与 `docker compose config --quiet`，确认五个后端、前端镜像均可构建且 compose 无语法/变量错误；保留每条命令退出码。
- [ ] 7.3 使用全新数据卷执行一次全量 `docker compose up -d`，等待 mysql/redis/五后端/web 健康；验证 MySQL 表与字典、Redis 认证、五服务 `/actuator/health`、前端首页和经 Nginx 的 gateway 只读接口。若模型密钥未提供，使用 `local`/Mock 或明确记录未验证真实模型链路。
- [ ] 7.4 验证数据持久化：在 MySQL 写入测试记录并生成 graph checkpoint/A2A 任务文件，执行 `docker compose down` 后重新 `up`，确认数据库记录与运行目录文件保留；再验证只有显式卷清理才删除这些数据。
- [ ] 7.5 验证宿主端口冲突场景：保持本机 mysqld/redis-server 运行，使用默认 `13306/16379` 启动全量栈，确认不与 3306/6379 冲突；再临时修改 `MYSQL_HOST_PORT`/`REDIS_HOST_PORT`/`WEB_HTTP_PORT` 并重新渲染配置，确认自定义端口生效。
- [ ] 7.6 检查最终差异不含 `.env.local`、真实密码/令牌、`target/`、`node_modules/`、`dist/`、日志或运行数据；运行 `git status --short` 与 `git diff --check`，确认未回滚或格式化用户已有的前端在途修改。

## Workflow follow-up

- 完成实现与验收后，按项目流程审阅并归档该 OpenSpec 变更。
