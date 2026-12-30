# Proposal: 将项目改造为模块化单体并发布 monolith v1.0

## Why

当前仓库虽已保留 7 个 Maven 模块，但运行时拆成 5 个后端进程（`gateway:8080`、`app:8081`、`runtime:8082`、`rdmp:8084`、`graph:8085`），并用 HTTP / A2A 在网络层连接。单机内网演示与本地开发需要同时维护五个进程、五套端口与配置、启动脚本和跨进程超时/不可达排障，运行与部署成本高于当前演示与交付需求。

本次将所有能力收敛为**模块化单体**：保留现有 Maven 模块、包结构、能力边界与既有 HTTP 前缀，但只打包一个可执行 jar、只启动一个 Spring Boot 进程，模块间改为进程内调用，并在 README 中以 `monolith v1.0` 作为本版本名称记录交付内容。

## What Changes

- **单进程单 jar**：`echannel-agent-app` 作为模块化单体组装根，聚合 `common`、`core`、`runtime`、`graph`、`rdmp`、`gateway` 模块，产出唯一可执行包 `echannel-agent-app/target/echannel-agent.jar`；默认监听 `8080`，支持 `--server.port` 覆盖与既有 `local` / `newland` / `agnes` / `prod` profile。
- **进程内调用**：`app`/`runtime` 访问 RDMP、`graph` 工作流工具访问 RDMP、`graph` 分析委托访问 `runtime`、`app` 的 A2A 运行时模式均改为进程内适配实现；保留 A2A 1.0、AG-UI 与 MCP 对外端点及其授权、只读、幂等和失败可读语义。
- **统一入口与旧前缀兼容**：单进程入口继续接受 `/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**`，在进程内完成 `StripPrefix=2` 等价的前缀剥离、Trace/User 头透传、三前缀共用令牌桶限流（`/api/rdmp/**` 与运维接口豁免）、`gateway.route` / `gateway.route.miss` / 限流日志。
- **直连协议路径收敛（BREAKING）**：原 `runtime` 与 `graph` 各自暴露的 `/a2a`、`/.well-known/agent-card.json`、`/agui` 在单进程内路径冲突，统一改为经旧前缀 `/api/runtime/**`、`/api/graph/**` 访问；AgentCard 声明的端点地址同步为单体地址。
- **配置与装配去冲突**：单一根配置（`app` 的 `application.yml` 显式导入各模块专属配置）替代多份互相覆盖的根 `application.yml`；排除其他服务的 `@SpringBootApplication` 类避免重复自动配置；解决同名 Bean 冲突（如 `GlobalExceptionHandler`）与同前缀配置属性绑定冲突。
- **模块兼容独立启动**：保留各模块原有启动类、默认端口与独立配置作为回退/调试能力；单体启动时不装配这些独立入口。
- **脚本、容器与文档**：`scripts/demo-up.ps1/.sh` 默认改为单进程启动（保留 `-WithWeb`、`-Agui`、`-Profile`、`-Stop` 等参数语义）；`Dockerfile` 暴露 `8080`；冒烟脚本基址改为单体 8080 前缀入口；前端继续独立构建（Vite `:5173` 代理 `http://localhost:8080` 不变）；README 同步单体拓扑，并在「版本说明」新增 `### monolith v1.0` 条目。
- **不变项**：不修改业务接口语义、错误码、数据库结构、`scripts/mysql/*`、模型通道配置与前端业务功能；不删除 Maven 模块，不合并前端进 jar。

## Capabilities

### New Capabilities

- `monolith-runtime`: 模块化单体的运行契约：单进程单可执行 jar、默认端口与 profile、统一入口前缀与进程内路由、进程内模块调用与独立启动回退边界、单体装配约束（扫描/Bean/配置去冲突）。

### Modified Capabilities

- `a2a-agent-interop`: 服务间 A2A 调用在单体内改为进程内适配，保留 AgentCard 发布、A2A 1.0 端点、任务去重/轮询与失败可读语义。
- `gateway-rate-limit`: 限流执行位置由独立网关进程改为单体入口过滤链，保持三前缀共用令牌桶、`/api/rdmp/**` 与运维接口豁免、结构化 429。
- `ops-observability`: 启动报告由五进程各一条改为单进程一条（独立启动时保持各服务一条）；`gateway.route` 上游字段改为进程内目标标识；路由日志与限流日志口径适配单体入口。
- `graph-requirement-workflow`: 工作流工具面与需求分析委托在单体内走进程内执行，保留节点工具许可、只读分析、检查点与幂等语义。
- `dev-standards`: 允许 `app` 作为单体聚合根依赖各服务模块；服务间进程内调用经 `common`/`core` 端口接口解耦；`gateway`/`rdmp` 不依赖 `core` 等既有边界保持。

## Impact

- **代码 / 构建**：根 `pom.xml`、`echannel-agent-app/pom.xml`（聚合依赖与打包）、`AgentApplication`（扫描排除）、各模块 `application.yml`（改为专属配置导入）、RDMP 客户端与工作流工具/A2A 适配（新增进程内实现）、网关过滤链（入口限流/路由/日志）、相关单元测试与集成测试。
- **接口**：经 `http://localhost:8080/api/{agent,rdmp,graph,runtime}/**` 的外部前缀与 `StripPrefix=2` 语义保持；直连 `/a2a`、`/.well-known/agent-card.json`、`/agui` 改为经模块前缀访问；独立启动模块时原端口与路径保持。
- **运维 / 脚本**：`scripts/demo-up.ps1`、`scripts/demo-up.sh`、`scripts/e2e-smoke.*`、`scripts/smoke-rdmp.sh`、`Dockerfile`、`README.md`（模块结构/内网演示/启动/关键配置/接口/拓扑/版本说明等章节）、`docs/ARCHITECTURE.md`、`spec.md` 同步。
- **依赖**：不新增第三方库；仅调整 Maven 模块间的内部依赖与打包方式。
