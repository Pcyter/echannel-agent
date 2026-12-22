# 测试报告：摘除网关查看页 + Agent 全局限流 + 前端请求超时

| 字段 | 值 |
|---|---|
| task_id | TASK-20261220-gateway-cleanup-ratelimit |
| 执行人 | Terra（AI，单人项目角色合并） |
| 报告日期 | 2026-12-22 |
| 验收基线 | acceptance.feature S1–S9（对应两份 OpenSpec delta spec 全部 Scenario） |

## 一、静态检查

| 项 | 命令 | 结果 |
|---|---|---|
| 网关单测 | `mvn -pl echannel-agent-gateway -am test` | **PASS**：TokenBucketTest 5/5、RateLimitFilterTest 4/4，共 9 例 0 失败 |
| 网关打包 | `mvn -pl echannel-agent-gateway -am -DskipTests package` | **PASS**：生成 `echannel-agent-gateway.jar` |
| 前端构建 | `npm run build`（vue-tsc --noEmit && vite build） | **PASS**：1628 modules transformed，仅 chunk>500kB 常规告警 |
| 残留引用 | `grep -rn "from.*gateway/health\|GatewayView\|listGatewayRoutes\|GATEWAY_ROUTES_PATH\|GatewayRouteView" src` | **PASS**：零残留（`/api/v1/gateway/health` 路径字符串为 `pingRdmp` 保留项，非模块引用） |

## 二、真实 HTTP 验证（网关单进程，local profile）

启动：`java -jar echannel-agent-gateway.jar --spring.profiles.active=local`，配置 capacity=10 / refill=5。

| 场景 | 操作 | 结果 |
|---|---|---|
| S2 僵尸接口下线 | `GET /api/v1/gateway/routes` | **404** ✓ |
| S2 僵尸接口下线 | `GET /api/v1/gateway/health/agent` | **404** ✓ |
| S2 健康聚合保留 | `GET /api/v1/gateway/health` | **200**，`targets` 含 rdmp/agent ✓ |
| S3/S4 超限 429 | 30 并发 `POST /api/agent/api/v1/chat` | 6×**429** + 其余 500（上游未起）；429 体 `{"code":4290,"message":"请求过于频繁，请稍后再试","traceId":"verify-trace-002"}`，与请求头 `X-Trace-Id` 一致 ✓ |
| S5 令牌恢复 | 打空桶后等 2s 再请求 | 非 429（500=已放行到上游），令牌按 5/s 恢复 ✓ |
| S6 非 Agent 路径不受限 | 打空桶后 `GET /api/rdmp/api/v1/requirements` | **500**（上游未起，非 429）✓ |
| S6 健康接口不受限 | 打空桶后 `GET /api/v1/gateway/health` | **200**（非 429）✓ |

> 注：本轮 500 均为上游 app/rdmp 未启动导致的转发失败，与限流无关；判定口径为"是否 429"。

## 三、浏览器端到端验证（agent-browser + 全链路 demo）

启动：`scripts/demo-up.ps1 -SkipBuild -WithWeb`（gateway 8080 + app 8081 + rdmp 8084 + web 5173）。

| 场景 | 操作 | 结果 |
|---|---|---|
| S1 网关 Tab 摘除 | 打开首页快照 | 顶栏仅 对话/状态/需求/项目/字典 五个按钮，无"网关" ✓ |
| S7 超时文案 | 页面内 `import('/src/api/http.ts')`，`timeoutMs=1` 调用 | 抛 `ApiError{code:-1, name:'ApiError', message:'请求超时（0.001 秒无响应），请稍后重试', traceId:'ui-timeout'}`，1ms 即中断 ✓ |
| S9 429 文案通道 | 页面内并发打空桶后 `http()` 调 agent 请求 | 24/25 抛 `ApiError{code:4290, message:'请求过于频繁，请稍后再试', traceId:'ui-429-catch'}`，与请求 traceId 一致；ChatPanel catch 分支展示 `e.message` ✓ |
| S8 chat 长超时 | `client.ts` 代码核对 + 类型检查 | `chat()` 传 `timeoutMs: 180_000`，其余调用走默认 60s ✓ |
| 5.1 正常对话 | UI 输入"你好，请介绍一下你自己"并发送 | 助手气泡正常返回文本 + 置信度标签，无超时/429 误伤 ✓ |
| 5.1 RDMP 列表 | 点击"需求"Tab | 需求管理页正常渲染：8 状态统计 + 需求列表 + 筛选控件 ✓ |

## 四、S9 错误气泡呈现方式说明

- 429 与超时均经 `http.ts` 抛 `ApiError(message)`；`ChatPanel.vue` 的 `catch` 分支以 `e.message` 渲染 `.msg--error` 气泡（既有代码，零改动）。
- 浏览器验证采用页面内直接调用 `http.ts` 捕获 `ApiError` 对象的方式记录响应证据（见上表），等价于气泡所展示的 message 来源；UI 正常对话亦验证了气泡渲染路径可用。

## 五、结论与遗留

- **结论**：S1–S9 全部验收场景通过；本变更两个 delta spec 的行为要求均已实现并验证。可进入门禁检查与终审。
- **遗留 WARN**：
  1. 工作区混入另一在途变更 `chat-rdmp-tool-calling` 的半成品，全项目 `mvn -DskipTests package` 因 app 测试代码编译错误失败；本变更 gateway 模块独立构建/测试通过，不受影响。
  2. 未产出 UI 截图（roles.luna=false，按项目约定以浏览器快照/响应证据替代）。
  3. commit 号待提交后回填 trace.json。
