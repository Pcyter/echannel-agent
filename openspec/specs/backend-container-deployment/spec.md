# backend-container-deployment Specification

## Purpose

为后端五个可独立启动的 Spring Boot 服务、MySQL、Redis 与 Vue 前端提供一致、可重复、可配置且不泄露本地密钥的 Docker 构建与全量编排交付能力，使开发者和部署人员能用同一套脚本完成镜像构建、初始化、启动、健康检查、日志查看、停止和数据保留。

## Requirements

### Requirement: 五个可启动服务均有独立镜像构建入口

系统 SHALL 为 `gateway`、`app`、`runtime`、`rdmp`、`graph` 五个可启动后端模块分别提供 Docker 构建入口；每个镜像 MUST 基于 JDK/JRE 21，使用 Maven reactor 构建所需模块及其内部依赖，并复制该模块对应的可执行 jar。`common` 与 `core` 作为库模块 MUST NOT 被当作独立服务镜像或独立进程编排。

#### Scenario: 单独构建某个服务镜像

- **WHEN** 执行者在仓库根目录按文档执行 `docker build -f echannel-agent-runtime/Dockerfile -t echannel-agent-runtime:<tag> .`
- **THEN** Docker 构建成功，镜像内存在 `echannel-agent-runtime-exec.jar`，且容器默认启动命令指向该 jar 与正确的主类产物

#### Scenario: 五个服务产物一一对应

- **WHEN** 检查五个模块的 Dockerfile 与 Maven `finalName/classifier`
- **THEN** gateway、app、rdmp、graph 分别使用 `echannel-agent-<service>.jar`，runtime 使用 `echannel-agent-runtime-exec.jar`，不存在把普通库 jar 或错误 exec jar 作为启动入口的情况

### Requirement: 前端提供 Nginx 生产镜像

系统 SHALL 为 `echannel-agent-web` 提供多阶段 Docker 构建：Node 阶段执行依赖安装与 `npm run build` 产出静态文件，运行阶段由 Nginx 托管静态资源，并把同源 `/api/**` 请求反向代理到 `gateway:8080`。前端镜像 MUST NOT 依赖 Vite 开发服务器，也 MUST NOT 把 `node_modules` 或本地 `.env` 复制进运行阶段。

#### Scenario: 构建并访问前端站点

- **WHEN** 执行者构建前端镜像并启动 web 容器，浏览器访问暴露的前端端口（默认 8088）
- **THEN** 页面返回 Vue 控制台静态资源，且页面发出的 `/api/agent/**` 等请求经 Nginx 转发到 gateway 容器，不出现浏览器跨域或请求落到前端容器自身 404

#### Scenario: 前端构建期变量可配置

- **WHEN** 构建镜像时传入 `VITE_API_BASE`、`VITE_GATEWAY_URL`、`VITE_WORKFLOW_WRITE_PATH` 等构建参数
- **THEN** 构建产物使用传入值；未传入时采用代码内默认同源相对路径（`/api/agent/api/v1`）与工作流写开关默认值

### Requirement: Compose 全量编排覆盖八服务且服务寻址可配置

系统 SHALL 提供一个根级 compose 文件，定义五个后端服务、`mysql`、`redis`、`web` 共八个服务，以及容器内端口、依赖关系、重启策略、健康检查和容器网络。网关路由、app 到 runtime/graph/rdmp 的地址、graph 到 runtime/rdmp 的地址、rdmp 到 MySQL、app/runtime 到 Redis、Nginx 到网关的地址 MUST 通过环境变量或 compose 服务名注入，默认值 MUST 使用 compose 服务名而非 `localhost`。

#### Scenario: 一键启动全量栈

- **WHEN** 执行者准备模型参数（可为 Mock）后运行 `docker compose up -d`
- **THEN** 八个容器均被创建；gateway 暴露 8080，app、runtime、rdmp、graph 分别暴露 8081、8082、8084、8085，前端暴露 8088，MySQL/Redis 宿主映射默认避让为 13306/16379，容器之间通过服务名互通

#### Scenario: 后端与中间件默认走容器服务名

- **WHEN** 在 compose 网络内检查关键环境变量
- **THEN** gateway 四个上游分别指向 `http://app:8081`、`http://runtime:8082`、`http://graph:8085`、`http://rdmp:8084`；rdmp 的 `RDMP_DB_URL` 主机为 `mysql:3306`；app/runtime 的 `REDIS_HOST` 为 `redis`；Nginx 代理目标为 `http://gateway:8080`，均不使用 `localhost`

### Requirement: MySQL 容器自动初始化并持久化业务库

系统 SHALL 使用 MySQL 8 官方镜像作为 compose 服务，配置 `MYSQL_DATABASE=rdmpdb`、`MYSQL_ROOT_PASSWORD`（或独立业务账号）与命名数据卷，并把 `scripts/mysql/` 下按文件名排序的初始化脚本挂载到 `/docker-entrypoint-initdb.d`。初始化 MUST 仅在数据卷为空（首次初始化）时执行；已有数据卷重启时 MUST NOT 重复覆盖数据。

#### Scenario: 首次启动自动建库建表与字典数据

- **WHEN** 使用全新数据卷启动 mysql 与 rdmp
- **THEN** MySQL 自动创建 `rdmpdb`，依次执行 `01_schema.sql` 至 `04_*.sql`，rdmp 容器可通过 `mysql:3306` 连接并访问需求表与字典数据

#### Scenario: 重启不重复初始化

- **WHEN** mysql 数据卷已有数据，执行 `docker compose down`（不带 `-v`）后重新 `up`
- **THEN** `/docker-entrypoint-initdb.d` 脚本不再次执行，已有业务数据保留

### Requirement: Redis 容器带认证与持久化

系统 SHALL 使用 Redis 7 官方镜像作为 compose 服务，通过 `requirepass` 或等价命令参数启用密码，开启 AOF 或 RDB 持久化并挂载命名数据卷。app/runtime 的 `REDIS_PASSWORD` MUST 与 Redis 服务密码由同一组环境变量派生，MUST NOT 在镜像中硬编码生产密码。

#### Scenario: 后端通过密码连接容器 Redis

- **WHEN** app/runtime 使用 compose 注入的 `REDIS_HOST=redis` 与一致的 `REDIS_PASSWORD` 启动
- **THEN** 自有会话/历史存储与 harness 分布式状态可连接 Redis，不带密码或密码错误时连接被拒绝且日志可读

### Requirement: 密钥与环境差异通过环境注入

系统 SHALL 提供不包含真实密码、令牌或私有密钥的环境变量样例文件，并在 compose 中透传 profile、MySQL/Redis 密码、模型通道、服务间 URL、JVM 参数、前端端口、中间件宿主端口和运行时开关。真实 `.env` 或 `.env.local` MUST 被版本忽略；镜像层 MUST NOT 复制本地 `.env.local`。

#### Scenario: 自定义密码与端口启动

- **WHEN** 执行者在 `.env` 中修改 `MYSQL_ROOT_PASSWORD`、`REDIS_PASSWORD`、`MYSQL_HOST_PORT`、`REDIS_HOST_PORT`、`WEB_HTTP_PORT` 后启动
- **THEN** MySQL/Redis 服务密码与后端连接密码一致，宿主按自定义端口映射，前端按自定义端口可访问，样例文件本身不含真实密钥

### Requirement: 健康检查覆盖 HTTP 与中间件

五个后端服务 SHALL 声明基于 `/actuator/health` 的容器健康检查；MySQL SHALL 使用 `mysqladmin ping` 或等价检查，Redis SHALL 使用带密码的 `redis-cli ping`，前端/Nginx SHALL 使用 HTTP 请求首页或专用健康路径。健康检查 MUST 使用容器内端口与服务名/localhost，MUST NOT 依赖从宿主机访问其他容器。

#### Scenario: 全栈健康状态可观测

- **WHEN** 全量栈完成启动且各服务就绪
- **THEN** `docker compose ps` 中五个后端、mysql、redis、web 均为 `healthy`（或 web 至少为 running 且首页探测成功），编排脚本据此判断整体就绪

#### Scenario: 应用未就绪时不报告健康

- **WHEN** 某服务进程仍在启动、Actuator/中间件探测失败
- **THEN** 容器状态保持 `starting` 或变为 `unhealthy`，编排脚本的等待逻辑不得在健康检查失败时宣称部署成功

### Requirement: 容器运行数据与日志可持久化和清理

系统 SHALL 为 MySQL 数据、Redis 数据、graph 检查点、runtime A2A 任务、AgentScope 工作区以及可选应用日志声明命名卷或绑定挂载约定。停止并删除容器时，默认 MUST 保留全部数据卷；清理脚本 MUST 提供显式参数或命令删除卷，并在执行前提示该操作不可逆（含数据库数据）。

#### Scenario: 重启后业务与运行数据保留

- **WHEN** MySQL 已写入需求、graph 已写入检查点或 runtime 已写入任务状态，随后执行 `docker compose down` 后重新 `up`
- **THEN** 对应命名卷中的数据库记录、检查点和任务数据仍可被新容器读取

#### Scenario: 显式清理卷

- **WHEN** 执行者运行带清理数据参数的脚本或文档中的 `docker compose down -v` 命令
- **THEN** 脚本先要求确认或要求显式 `--volumes` 参数，确认后才删除 compose 管理的全部卷（含 MySQL/Redis 数据）；普通停止命令不删除数据卷

### Requirement: Runtime 沙箱采用最小权限且不默认暴露宿主 Docker

系统 MUST NOT 在默认 compose 配置中把宿主机 Docker socket 挂载进 runtime 容器，也 MUST NOT 默认授予 `privileged`。需要启用 Harness Docker 沙箱时，系统 SHALL 提供独立的显式 override 文件或文档化配置，说明挂载 Docker socket、拉取沙箱镜像和宿主机 daemon 风险；不需要宿主沙箱时，可通过 `AGENT_HARNESS_SANDBOX_ENABLED=false` 让 runtime 以关闭沙箱的配置启动。

#### Scenario: 默认配置不挂载 Docker socket

- **WHEN** 审查默认 `docker-compose.yml`
- **THEN** runtime 服务不存在 `/var/run/docker.sock`、`//var/run/docker.sock` 或等价 npipe 挂载，也不存在 `privileged: true`

#### Scenario: 显式启用宿主 Docker 沙箱

- **WHEN** 执行者使用文档指定的沙箱 override 文件启动 runtime，并接受 Docker socket 风险
- **THEN** compose 合并配置中才出现 Docker socket 挂载和 `AGENT_HARNESS_SANDBOX_ENABLED=true`，文档同时说明沙箱镜像、daemon 权限与回滚方式

### Requirement: 提供跨平台运维入口与部署文档

系统 SHALL 至少提供一套可在当前 Windows 环境使用的 PowerShell 脚本，并提供等价 POSIX Shell 脚本，用于构建镜像、启动、查看状态/日志、停止和清理。脚本与 README 或独立部署文档 MUST 给出前置条件、环境变量、MySQL 自动初始化说明、启动顺序、健康验证命令、访问入口（前端地址、网关地址）、常见故障排查（端口冲突、密码不一致、初始化未执行、Redis 监听）和回滚/停止方式。

#### Scenario: Windows 执行者按文档完成全量操作

- **WHEN** 执行者在 Windows PowerShell 5.1+ 中按文档运行构建、启动、状态和停止命令
- **THEN** 脚本能解析仓库根目录与 compose 文件，参数错误或 compose 失败时返回非零退出码，并输出可定位的错误信息

#### Scenario: 文档命令与实际文件一致

- **WHEN** 按部署文档逐条检查文件路径、compose 服务名、端口、环境变量和脚本参数
- **THEN** 文档引用的文件均存在，端口与八个服务实际配置一致，示例命令可直接替换环境值后执行
