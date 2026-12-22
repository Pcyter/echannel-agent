# Design

## Context

网关 `echannel-agent-gateway`(:8080) 是 Spring Cloud Gateway 的 **Servlet WebMVC 版**（`spring-cloud-starter-gateway-server-webmvc`，Boot 4.0.8 / Java 21），已有一个最高优先级的 `TraceHeaderFilter`（生成 traceId、写 MDC、透传下游）与 `GatewayProps`（`gateway.*` 配置绑定，含 G03 探活）。前端经统一 `http.ts` 出口（fetch、注入 X-Trace-Id/X-User-Id、解 `{code,message,data,traceId}` 信封、失败抛 `ApiError`）访问网关；ChatPanel 的 catch 分支已将 `ApiError.message` 以错误气泡渲染。`/api/agent/chat` 为同步 JSON 响应（LLM 长耗时）。

动机见 proposal.md；行为要求见 specs/ 下两份 delta。

## Goals / Non-Goals

**Goals:**

- 网关对 `/api/agent/**` 提供全局限流，超限返回结构化 429，阈值可配
- 前端请求具备可覆盖的默认超时，超时/429 提示经既有错误气泡展示
- 摘除"网关查看"前端页与其僵尸后端接口，探活（G03）完整保留

**Non-Goals:**

- 不做多实例分布式限流（当前网关单实例）
- 不做按 IP / 按用户维度的限流（仅全局 QPS）
- 不清理 `rdmp/store.ts` 的死函数 `pingRdmp`（另行处理，见 Open Questions）
- 不新增 Redis / 任何运行时依赖
- 不改 RDMP 路由行为与探活调度

## Decisions

**D1 限流实现：自写 Servlet Filter + 单机令牌桶**
- 落点：新 `filter/RateLimitFilter`（`OncePerRequestFilter`），`@Order` 排在 `TraceHeaderFilter`（HIGHEST_PRECEDENCE）之后一级，令牌桶不可用时能取到 MDC 里的 traceId
- 备选：SCG 官方 `RequestRateLimiter`（webmvc 变体对 `RedisRateLimiter` 的兼容性未验证，且强制引 Redis）；Bucket4j（引依赖，单实例场景收益为零）。单实例网关 + 零依赖，自写 100 行内即可满足规格
- 算法：令牌桶，容量 10、每秒补充 5（默认值，`gateway.rate-limit.capacity / refill-per-second` 配置），取不到令牌立即 fail-fast，不排队

**D2 作用范围：仅 `/api/agent/**`，OPTIONS 放行**
- 以请求路径前缀判定；CORS 预检 OPTIONS 请求不消耗令牌（否则预检失败会被误判为限流）
- `/api/rdmp/**` 与 `/api/v1/gateway/**` 不经过桶逻辑（规格 Scenario 直接可测）

**D3 超限响应：HTTP 429 + 业务信封**
- 响应体沿用 `{code, message, traceId}` 结构；`code=4290`（rdmp 业务错误码占 1001–1010，另起一段避免冲突）；`message="请求过于频繁，请稍后再试"`；`traceId` 取 MDC（TraceHeaderFilter 已写入）并回写响应头
- `Content-Type: application/json`；前端 `http.ts` 既有逻辑对 `!response.ok || code!=0` 已抛 `ApiError(message)`，429 无需前端特殊分支即可展示

**D4 前端超时：AbortController，默认 60s、可按请求覆盖**
- `http.ts` 在 fetch 上挂 `AbortController` + `setTimeout`；超时抛 `ApiError(-1, "请求超时（60 秒无响应），请稍后重试", traceId)`
- `HttpOptions` 增加 `timeoutMs?: number`；`api/client.ts` 的 chat 调用显式传 180s（LLM 长耗时），其余请求用默认
- ChatPanel 零改动：catch 分支展示 `e.message`

**D5 摘除范围（推荐档）**
- 前端：App.vue 删 `gateway` Tab 与 `GatewayView` 挂载；删 `views/GatewayView.vue`、`gateway/health.ts`；`api/gateway.ts` 删 `listGatewayRoutes`/`GatewayRouteView`；`gateway/config.ts` 删 `GATEWAY_ROUTES_PATH`。`fetchGatewayHealth`/`GatewayTargetHealth` 保留（`pingRdmp` 引用）
- 网关：删 `web/GatewayRoutesController.java`；`GatewayHealthController` 删 `healthOne` 方法，`/health` 聚合与 `HealthProbeService` 原样保留

**D6 配置绑定：并入既有 `GatewayProps`**
- 在 `GatewayProps` 下加 `RateLimit` 嵌套类（`gateway.rate-limit.*`），与探活配置同处一个类、同一个 yml 文件，保持网关配置单一入口

## Risks / Trade-offs

- [单机令牌桶不跨实例] → 当前部署网关单实例，无影响；将来多实例时换 Bucket4j + Redis，规格（delta）不变，仅实现替换
- [429 错误码 4290 与业务码冲突] → 业务码段为 1001–1010，4290 独立成段；前端 `errorText` 映射表无需新增（message 本身可读）
- [默认 60s 超时对 chat 偏短] → chat 单独 180s；其余 RDMP 请求 60s 充裕
- [摘除接口属 BREAKING] → 已核实 `/routes` 与 `/health/{id}` 无前端以外的消费方；回滚 = revert 单 commit
- [Boot 4 测试基建坑（无 AutoConfigureMockMvc）] → 网关侧验证用单元测试（令牌桶纯逻辑）+ 既有 demo 冒烟脚本 curl 打 429，不赌 MockMvc 集成测试

## Migration Plan

1. 网关先上（加 Filter、删两个接口；对前端无感——该页还在但请求 404 属可接受窗口，建议同一发布窗口完成）
2. 前端随后（删 Tab 与视图）
3. 回滚：git revert 对应 commit（前后端各一个 commit，可独立回退）

## Open Questions

- `pingRdmp` 死函数与 `/health` 聚合接口的唯一剩余消费者问题——是否后续以 S 档单独清理？（可延期，不影响本变更的规格与任务分解）
- `code=4290` 的具体数值可在实现时复核（不影响行为语义，message/HTTP 状态码是规格主体）
