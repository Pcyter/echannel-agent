# Proposal

## Why

当前后端由 7 个 Maven 模块、5 个 Spring Boot 进程（gateway `:8080`、app `:8081`、runtime `:8082`、rdmp `:8084`、graph `:8085`）构成，模块之间经由网关路由、A2A JSON-RPC、跨服务 REST 与 MCP 传输协作。本地联调与部署需要同时拉起多进程并维护多套 `application.yml`、`logback-spring.xml`、`TraceIdFilter` 与 `GlobalExceptionHandler`，运维成本高、失败面大，跨进程调用也带来不必要的序列化与超时问题。

把后端收敛为单一 Maven 模块、单一 Spring Boot 应用与单一可执行 jar，用统一 `/api/v1/**` 路由和进程内调用消除网关与跨服务协议，可显著降低构建、启动、排障与部署复杂度。

## What Changes

- **BREAKING（构建结构）**：根 `pom.xml` 由 `packaging=pom` 的多模块聚合改为单体应用 `packaging=jar`；删除 7 个子模块 `pom.xml` 与 `<modules>`，依赖与插件统一到根 `pom.xml`。源码与测试按原包路径 `com.nxch.agent.{common,core,app,rdmp,graph,runtime}` 合并至根 `src/main`、`src/test`，以 `git mv` 保留历史。
- **BREAKING（部署拓扑）**：5 个启动入口合并为唯一 `com.nxch.agent.app.AgentApplication`，单进程监听单端口（默认 `8080`），产出单一 `target/echannel-agent.jar`；其余 `*Application` 与 `RuntimeApplication` 扫描排除项删除。
- **BREAKING（对外路由）**：移除 `echannel-agent-gateway` 模块与 `/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 前缀；原网关剥离前缀后的路径回归统一 `/api/v1/**` 命名空间（对话、会话、需求、字典、统计、工作流、调试视图），AG-UI 流入口统一为 `/api/v1/agui`。旧前缀路径返回 404。
- **BREAKING（跨服务协议）**：删除 A2A 1.0 HTTP 端点（`/.well-known/agent-card.json`、`/a2a`）、`HttpJsonRpcA2aClient`、A2A 任务存储与 MCP server starter；app→runtime、graph→runtime、graph→rdmp、runtime→rdmp 全部改为进程内直接调用，保留守门、脱敏、审计、授权、版本乐观锁与幂等语义。
- **合并横切件**：5 份 `application.yml` 合并为 1 份，3 份 `logback-spring.xml` 合并为 1 份；2 个 `GlobalExceptionHandler` 合并为 1 个并按域保留错误码语义，2 个 `TraceIdFilter` 合并为 1 个；启动报告由五进程各输出一条改为单进程输出一条 `service.started`。
- **保留并迁移横切能力**：对话类入口全局 QPS 限流（默认桶容量 10、补充 5/s，超限 429 / `code=4290`）由应用入口过滤器承载，作用于统一路由；`traceId` 写入 MDC 与响应头，模型出站继续透传 `X-Trace-Id`；`%mask` 日志脱敏与 `config/{logging,redis,datasource}.yml` 的环境变量口径不变。
- **前端与构建脚本**：`echannel-agent-web` 保持独立 Vite 构建，代理改为直连单体端口，前端 API 基址去掉网关前缀；同步更新 `Dockerfile`、`scripts/demo-up.*`、`scripts/e2e-smoke.*`、`scripts/smoke-rdmp.sh`、`README.md`、`docs/ARCHITECTURE.md` 与 `.claude/skills/dev-standards/SKILL.md`。
- **不做**：不把 Vue 前端产物嵌入后端 jar；不改 DTO 字段、业务错误码（1001–1010）与数据库/Redis 数据结构；不新增注册中心或 RPC 框架。

## Capabilities

### New Capabilities

- `monolith-single-application`: 单一构建产物、单一进程与单端口的部署、配置、日志与启动报告行为。
- `monolith-unified-api`: 统一 `/api/v1/**` 路由、统一异常信封、对话类入口限流、链路标识与前端代理契约。
- `monolith-in-process-collaboration`: 原跨进程委托与数据面调用转为进程内调用时的只读边界、授权校验、幂等与失败语义。

### Modified Capabilities

- `gateway-rate-limit`: 网关已移除，移除全部 4 条网关限流要求，限流能力迁至 `monolith-unified-api`。
- `a2a-agent-interop`: 跨服务 A2A 协议已移除，移除全部 10 条 A2A 互联要求，协作边界迁至 `monolith-in-process-collaboration`。
- `ops-observability`: 移除网关路由/未命中/限流日志要求，更新关键节点清单、出站链路与启动报告为单进程口径。
- `dev-standards`: 模块分层、共享件归属、dto 位置与信封/链路上下文唯一实现由 Maven 模块口径改为单模块包边界口径。

## Impact

- **模块数**：7 → 1；约 200+ 个 Java 主源码与测试文件迁入根 `src/`，包路径不变。
- **端口**：8080/8081/8082/8084/8085 → 8080（可由 `--server.port` 或 `SERVER_PORT` 覆盖）。
- **HTTP 契约**：前端与外部调用方需从 `/api/{agent,rdmp,graph,runtime}/api/v1/**` 切到 `/api/v1/**`，AG-UI 改为 `/api/v1/agui`；响应信封、错误码与业务字段不变。
- **依赖裁剪**：移除 `spring-cloud-starter-gateway-server-webmvc`、`spring-ai-starter-mcp-server-webmvc`、AgentScope A2A/AG-UI starter 及内部 `com.nxch:echannel-agent-*` 坐标；保留 `spring-ai-alibaba-graph-core`、`agentscope-core`、MyBatis-Flex、MySQL、Redis、Lombok 等。
- **配置键**：删除 `agent.runtime.mode`、`agent.a2a.*`、`agent.workflow-tools.*`、`agent.rdmp.*`、`gateway.rate-limit.*` 的网关/远端地址语义；限流配置改为 `agent.rate-limit.*`，新增 `graph.checkpoint.*`、`agent.conversation.*` 等合并项。
- **治理文档**：`docs/ARCHITECTURE.md`、`docs/项目运行测试方案.md`、`README.md`、`.claude/skills/dev-standards/SKILL.md`、`.ai-collab/contracts/path-whitelist.json`、`.idea/*.xml` 需同步。
