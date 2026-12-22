# Sol 实现报告：摘除网关查看页 + Agent 全局限流 + 前端请求超时

| 字段 | 值 |
|---|---|
| task_id | TASK-20261220-gateway-cleanup-ratelimit |
| 负责人 | Sol（AI） |
| 关联变更 | OpenSpec `remove-gateway-view-agent-rate-limit`（spec-driven） |
| 报告日期 | 2026-12-22 |

## 一、交付清单（按 allowed_paths 逐条）

### 网关 `echannel-agent-gateway`

| 文件 | 动作 | 说明 |
|---|---|---|
| `web/GatewayRoutesController.java` | 删除 | `GET /api/v1/gateway/routes` 下线，无其它 Java 引用 |
| `web/GatewayHealthController.java` | 修改 | 删除 `healthOne`（`/health/{id}`）；`/health` 聚合保留，`HealthProbeService` 探活不变 |
| `config/GatewayProps.java` | 修改 | 新增 `RateLimit` 嵌套配置（capacity=10、refillPerSecond=5，double） |
| `resources/application.yml` | 修改 | 新增 `gateway.rate-limit`（capacity=10 / refill-per-second=5）显式配置 |
| `filter/RateLimitFilter.java` | 新增 | `OncePerRequestFilter`，`@Order(HIGHEST_PRECEDENCE+1)`；仅拦 `/api/agent/**`、OPTIONS 放行；超限 429 + `{code:4290,message,traceId}` 并回写 `X-Trace-Id`（由前置 TraceHeaderFilter 写入响应头）；内置线程安全单机令牌桶 |
| `test/.../TokenBucketTest.java` | 新增 | 5 例：容量内全过、耗尽拒绝、按速率恢复、补充封顶、非法参数 |
| `test/.../RateLimitFilterTest.java` | 新增 | 4 例：容量内转发、429 结构化响应、RDMP/网关路径不受限、OPTIONS 预检放行 |

### 前端 `echannel-agent-web`

| 文件 | 动作 | 说明 |
|---|---|---|
| `src/App.vue` | 修改 | 删除 gateway 视图类型、Tab、`GatewayView` import 与挂载；顶栏剩 对话/状态/需求/项目/字典 |
| `src/views/GatewayView.vue` | 删除 | 网关查看页整体摘除 |
| `src/gateway/health.ts` | 删除 | 30s 浏览器轮询摘除（唯一消费者为被删的 GatewayView） |
| `src/api/gateway.ts` | 修改 | 删 `listGatewayRoutes` 与 `GatewayRouteView`；保留 `fetchGatewayHealth` 与 `GatewayTargetHealth`（`rdmp/store.ts` 的 `pingRdmp` 仍引用） |
| `src/gateway/config.ts` | 修改 | 删 `GATEWAY_ROUTES_PATH`；保留 `GATEWAY_HEALTH_PATH` |
| `src/api/http.ts` | 修改 | `HttpOptions` 加 `timeoutMs?`；AbortController + setTimeout 实现超时（默认 60s，可覆盖），超时清理定时器并抛 `ApiError(-1, "请求超时（N 秒无响应），请稍后重试", traceId)`；非超时错误路径不变 |
| `src/api/client.ts` | 修改 | 请求收敛到 `http.ts` 统一出口（原先自带 fetch）；`chat` 传 `timeoutMs: 180_000`；X-User-Id 保持 `web-console`；X-Trace-Id 由统一出口生成 |

## 二、关键实现决策

1. **client.ts 收敛到 http.ts**：原 `client.ts` 自带 fetch（抛普通 `Error`），与 `design.md` D4「统一出口 + 共用错误通道」假设不符。为使 `timeoutMs` 可覆盖、429 与超时共用 `ApiError` 通道、ChatPanel 零改动展示 `e.message`，将 `request()` 改为委托 `http()`。BASE 取 `VITE_API_BASE`（相对路径）由 `gatewayUrl()` 统一拼网关出口。
2. **令牌桶内置于 RateLimitFilter**：作为 `public static final class TokenBucket`，测试通过 `RateLimitFilter.TokenBucket` 直接引用，无需新增顶层文件（allowed_paths 未列独立 TokenBucket.java）。
3. **refillPerSecond 用 double**：规格默认 5，但 double 便于单测用极小速率（0.0001）模拟"只消耗不补充"，语义兼容 int 配置。
4. **超时文案动态秒数**：`请求超时（${timeoutMs / 1000} 秒无响应），请稍后重试`，默认 60s、chat 180s 均正确显示，无需硬编码。

## 三、验证结果摘要

见 `test-report.md`。要点：

- 网关单测 9/9 通过（TokenBucket 5 + RateLimitFilter 4）
- 前端 `npm run build`（vue-tsc + vite）通过
- 真实 HTTP：僵尸接口 404、健康聚合 200、429 结构正确、RDMP/健康接口不受限流、令牌按速率恢复
- 浏览器端到端：顶栏无网关 Tab、正常对话通、RDMP 列表加载通、429 与超时经 `ApiError` 通道展示正确文案

## 四、范围外事项（未处理，留痕）

- 工作区混有另一在途变更 `chat-rdmp-tool-calling` 的半成品改动：`mvn -DskipTests package` 全项目失败于 `echannel-agent-app` 测试代码编译（`ProjectToolsTest.java:55`、`RequirementDialogueRuntimeTest.java:61`），与本变更无关；本变更涉及的 gateway 模块 `package`/`test` 独立通过。
- app 用 `local` profile 启动时偶发 `HttpMessageNotReadableException`（旧 jar 与当前源码不同步），重试后正常返回 200，非本变更引入。
- 8081 端口上 `--spring.profiles.active=newland` 的 java 进程为预先存在的常驻进程，未清理。
