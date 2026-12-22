# Proposal

## Why

前端"网关"页（GatewayView）是纯技术设施展示页，已无业务价值，且其后端配套接口（`/api/v1/gateway/routes`、`/api/v1/gateway/health/{id}`）要么唯一消费者就是该页、要么消费者早已不存在（V1.4 废除的 localStorage 管理页），属于应清理的僵尸面。同时，`/api/agent/**` 背后是 LLM 调用，成本高、响应慢：既无网关侧限流保护（内网演示下易被并发打挂），也无前端超时兜底（`http.ts` 的 `fetch` 会无限挂起，用户只看到对话转圈）。

## What Changes

- **BREAKING** 摘除前端"网关"查看功能：顶栏 Tab、`GatewayView.vue`、`gateway/health.ts`（30s 轮询）及 `api/gateway.ts` 中 routes 相关封装一并删除。
- **BREAKING** 摘除网关侧僵尸接口：删除 `GatewayRoutesController`（`GET /api/v1/gateway/routes`）与 `GatewayHealthController.healthOne`（`GET /api/v1/gateway/health/{id}`）。`GET /api/v1/gateway/health` 聚合接口与 `HealthProbeService` 30s 探活**保留**（`rdmp/store.ts pingRdmp` 仍引用，G03 探活需求不受影响）。
- 网关新增全局 QPS 限流：新增 Servlet `RateLimitFilter`（排在既有 `TraceHeaderFilter` 之后），仅拦截 `/api/agent/**`，单机令牌桶（QPS=5、burst=10，`application.yml` 可配），超限返回 HTTP 429 + 标准 `{code,message,traceId}` JSON 体。零新增依赖。
- 前端新增请求超时提示：`http.ts` 引入 AbortController 超时（默认 60s，`HttpOptions` 可按请求覆盖，chat 调用可单独调大），超时抛友好文案的 `ApiError`，经 ChatPanel 既有错误气泡展示；429 超限消息同样经此通道展示。

## Capabilities

### New Capabilities

- `gateway-rate-limit`: 网关对 `/api/agent/**` 请求的全局 QPS 限流——令牌桶阈值可配置、超限返回 429 与结构化错误体、其余路由不受影响。
- `web-request-timeout`: Web 前端请求超时控制——默认超时可配、超时中断后向用户展示可读提示、超时与业务错误共用既有错误展示通道。

### Modified Capabilities

（无——`openspec/specs/` 目前为空，无既有规格需要修改；"网关查看"摘除无对应存量规格。）

## Impact

- `echannel-agent-web/`：`src/App.vue`（删 Tab）、删 `src/views/GatewayView.vue`、删 `src/gateway/health.ts`、`src/api/gateway.ts`（删 routes 部分，保留 `fetchGatewayHealth`）、`src/api/http.ts`（加超时）、`src/gateway/config.ts`（删 `GATEWAY_ROUTES_PATH`）。
- `echannel-agent-gateway/`：新增 `filter/RateLimitFilter.java` + 配置绑定；删 `web/GatewayRoutesController.java`；`web/GatewayHealthController.java` 删 `healthOne`；`application.yml` 加限流配置项。
- API 面变化：`GET /api/v1/gateway/routes`、`GET /api/v1/gateway/health/{id}` 下线（消费方仅前端自身，无外部调用方）；`/api/agent/**` 新增 429 语义。
- 流程约束：按仓库 `.ai-collab` 规矩此变更属 L 档（跨模块 + 新功能），实现前需建任务卡（四件套 + allowed_paths + 验收场景），过 `check_ready` 硬闸后开工。
