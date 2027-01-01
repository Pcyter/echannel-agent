# Proposal

## Why

当前后端是 Maven 多模块工程，可独立启动的服务有 `gateway:8080`、`app:8081`、`runtime:8082`、`rdmp:8084`、`graph:8085` 五个，但仓库仅有一个过期的根 `Dockerfile`，只构建 app，且依赖预取清单没有覆盖新增模块。需要补齐按服务构建、统一编排、环境注入和健康检查的容器交付脚本，并提供自带 MySQL/Redis/前端的完整一键环境，降低联调与部署不一致风险。

## What Changes

- 为五个可启动后端服务分别提供模块级 Docker 构建文件：`echannel-agent-gateway`、`echannel-agent-app`、`echannel-agent-runtime`、`echannel-agent-rdmp`、`echannel-agent-graph`；`common`、`core` 是依赖库，不单独生成运行镜像。
- 新增根级 `docker-compose.yml`，一键构建并启动全量栈：五个后端服务 + MySQL 8 + Redis 7 + 前端 Nginx，共 8 个服务；配置容器网络内服务寻址、端口暴露、健康检查、重启策略与持久化卷。
- MySQL 容器首次启动时自动执行 `scripts/mysql/` 初始化脚本（建库 `rdmpdb` + 表结构与字典数据），数据卷持久化；Redis 容器带密码与数据卷。
- 中间件宿主端口避让：MySQL 映射 `13306`、Redis 映射 `16379`（可用环境变量覆盖），避免与本机已占用的 3306/6379 冲突；后端容器经 compose 服务名访问 `mysql:3306`、`redis:6379`，不依赖 `host.docker.internal`。
- 新增前端镜像 `echannel-agent-web`：多阶段构建（Node 构建 Vue 3 静态产物 + Nginx 托管），`/api` 反向代理到 `gateway:8080`；前端与后端同网段，浏览器仅需访问前端端口（默认 8088）。
- 新增容器环境变量样例与忽略规则，模型通道密钥、密码和端口均通过环境注入；不把真实密码或令牌写入镜像。
- 新增 `.dockerignore`，避免 `target/`、`.git/`、日志、本地密钥、运行数据和评测产物进入构建上下文。
- 提供 PowerShell 与 POSIX Shell 两套构建/启停/日志入口脚本，并补充容器部署说明。
- 为 runtime 的 Docker 执行沙箱提供安全默认值与显式可选覆盖：默认不挂载宿主机 Docker socket；需要沙箱时通过独立 override 文件和文档启用。
- 用新的多模块容器方案替换现有仅覆盖 app 的根 `Dockerfile`；原有本地 jar 启动脚本与业务接口保持不变。

## Capabilities

### New Capabilities

- `backend-container-deployment`: 定义后端五个 Spring Boot 服务、MySQL、Redis、前端 Nginx 共八个服务的独立镜像构建、compose 编排、外部依赖配置、持久化、健康检查、沙箱安全边界和容器运维入口要求。

### Modified Capabilities

无。本次不改变既有 REST/A2A/AG-UI 业务契约，只新增部署与交付行为；若实施中必须调整应用配置键，将在对应设计与任务中单独标注。

## Impact

- 新增/调整部署文件：五个后端模块的 `Dockerfile`、前端 `echannel-agent-web/Dockerfile` 与 Nginx 配置、根 `docker-compose.yml`、compose 沙箱 override、`.dockerignore`、`.env.docker.example`、`scripts/docker-*` 脚本和部署文档。
- 移除或替换现有根 `Dockerfile` 的单机 app 构建入口；`docker build .` 的旧用法将由 `docker compose build` 或 `docker build -f echannel-agent-<service>/Dockerfile .` 替代。
- 运行时依赖：MySQL 与 Redis 已由 compose 内置（含 `scripts/mysql/` 初始化脚本）；模型通道（Mock/newland/agnes/dashscope）仍由环境变量决定，外部模型服务不在编排内。
- 受影响模块：五个可启动后端服务与前端 `echannel-agent-web`；`common`/`core` 仅作为 Maven reactor 依赖进入镜像。
- 不涉及数据库表结构变更、Kubernetes 清单、CI 流水线或生产镜像仓库推送。
