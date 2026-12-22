# Tasks

## 0. 开工准入（仓库 `.ai-collab` L 档要求）

- [x] 0.1 在 `.ai-collab/tasks/TASK-20261220-gateway-cleanup-ratelimit/` 建任务卡、ADR、接口契约、验收场景（acceptance.feature，覆盖两份 spec 的 Scenario），allowed_paths 逐条列出本变更涉及的 web/gateway 文件及 `.ai-collab/**`
- [x] 0.2 任务卡记录开工基线 HEAD、评审人/时间与角色授标，运行 `python .ai-collab/gates/check_contract.py TASK-20261220-gateway-cleanup-ratelimit` 与 `python .ai-collab/gates/check_ready.py TASK-20261220-gateway-cleanup-ratelimit`，两者 PASS 后才进入实现

## 1. 网关：摘除僵尸接口

- [x] 1.1 删除 `GatewayRoutesController.java`，确认 `GET /api/v1/gateway/routes` 不再注册（启动网关后请求返回 404），且无其它 Java 引用
- [x] 1.2 删除 `GatewayHealthController.healthOne` 及不再使用的 import/路径映射，确认 `GET /api/v1/gateway/health` 仍返回 targets 且 `HealthProbeService` 探活不变（`mvn -pl echannel-agent-gateway -am package` 通过）

## 2. 网关：Agent 全局限流

- [x] 2.1 在 `GatewayProps` 增加 `RateLimit` 嵌套配置（`capacity` 默认 10、`refillPerSecond` 默认 5），`application.yml` 写入 `gateway.rate-limit` 显式配置；绑定后启动无配置报错
- [x] 2.2 实现线程安全的单机令牌桶（按时间补充、容量封顶），并为其编写纯单元测试覆盖：容量内全部通过、耗尽后拒绝、按速率恢复、补充不超过容量（`mvn -pl echannel-agent-gateway test` 全绿）
- [x] 2.3 实现 `RateLimitFilter`：仅拦 `/api/agent/**`、OPTIONS 放行、Order 在 `TraceHeaderFilter` 之后；超限直接写 HTTP 429 JSON `{code:4290,message:"请求过于频繁，请稍后再试",traceId}` 并带 `X-Trace-Id`；用 filter 级测试或 demo curl 验证 429 响应体与 traceId 一致
- [x] 2.4 验证 `/api/rdmp/**` 与 `/api/v1/gateway/health` 在 Agent 触发限流期间不受影响（连续打满 Agent 桶后立即请求这两类路径，均非 429）

## 3. 前端：摘除网关查看页

- [x] 3.1 `App.vue` 删除 `gateway` 视图类型、Tab 项、`GatewayView` import 与挂载；确认顶栏只剩 对话/状态/需求/项目/字典
- [x] 3.2 删除 `src/views/GatewayView.vue`、`src/gateway/health.ts`；`src/api/gateway.ts` 删除 `listGatewayRoutes` 与 `GatewayRouteView`（保留 `fetchGatewayHealth` 及类型）；`src/gateway/config.ts` 删除 `GATEWAY_ROUTES_PATH`，确认无残留 import
- [x] 3.3 运行 `npm run build`（vue-tsc + vite）通过，并 grep 确认 `GatewayView|listGatewayRoutes|GATEWAY_ROUTES_PATH|gateway/health` 在 src 下零引用

## 4. 前端：请求超时与提示

- [x] 4.1 `http.ts` 用 AbortController 实现超时（默认 60s，`HttpOptions.timeoutMs` 可覆盖），超时清理定时器并抛 `ApiError(-1, "请求超时（60 秒无响应），请稍后重试", traceId)`；非超时错误路径行为不变
- [x] 4.2 `api/client.ts` 的 chat 调用传 `timeoutMs: 180_000`，验证其余调用仍走默认值（类型检查通过、代码核对）
- [x] 4.3 浏览器验证：模拟慢响应时对话气泡展示超时文案；网关返回 429 时气泡展示"请求过于频繁，请稍后再试"（可用脚本/瞬时低阈值触发并截图或记录响应证据）

## 5. 联调与门禁

- [x] 5.1 按 demo 方式启动 gateway + app + web，完成一次正常对话与一次 RDMP 列表加载，确认限流与超时改动未影响正常链路；记录验证证据到 `.ai-collab` 任务目录
- [ ] 5.2 运行 `python .ai-collab/gates/run_all.py TASK-20261220-gateway-cleanup-ratelimit`，FAIL 清零、WARN 逐条记入任务卡决策日志；回填 commit 号与 trace.json

## Workflow follow-up

- 验收与终审通过后，按 `openspec archive` 流程归档本变更，将两份 delta 同步为主规格。
