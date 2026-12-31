# Spec Delta

## REMOVED Requirements

### Requirement: Agent 路由请求受全局 QPS 限流

**Reason**: 网关模块已移除，不再存在经网关转发的 `/api/agent/**`、`/api/graph/**`、`/api/runtime/**` 路由。
**Migration**: 由 `monolith-unified-api` 的「对话类入口统一限流」在同一进程入口承接，默认桶容量 10、补充 5/s，路径改为统一 `/api/v1/**`。

### Requirement: 限流仅作用于 Agent 路由

**Reason**: 网关前缀已下线，限流键由路由前缀改为统一路由下的对话类接口集合。
**Migration**: 见 `monolith-unified-api` 的「对话类入口统一限流」，对 `/api/v1/chat`、`/api/v1/chat/stream`、`/api/v1/agui`、`/api/v1/workflows/**` 共用同一令牌桶，需求平台与运维接口豁免。

### Requirement: 超限返回结构化 429 响应

**Reason**: 限流响应改由单体应用入口过滤器生成，不再由网关生成。
**Migration**: 响应结构保持 HTTP 429 + `code=4290` + 中文 `message` + `traceId`，见 `monolith-unified-api` 的「对话类入口统一限流」。

### Requirement: 限流阈值可配置

**Reason**: 配置从网关配置文件迁至单体主配置。
**Migration**: 使用 `agent.rate-limit.capacity`、`agent.rate-limit.refill-per-second` 与 `agent.rate-limit.log-max-per-second`。
