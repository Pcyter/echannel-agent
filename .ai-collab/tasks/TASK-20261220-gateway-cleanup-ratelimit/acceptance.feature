Feature: 摘除网关查看页 + Agent 全局限流 + 前端请求超时

  # 对应 OpenSpec delta specs: gateway-rate-limit / web-request-timeout
  # 场景编号 S1-S9，Sol 开工前由 Terra 写完、Opus 评审通过

  Background:
    Given 网关 echannel-agent-gateway(:8080) 与 echannel-agent-app(:8081) 已启动
    And 网关限流配置为 capacity=10、refill-per-second=5
    And 前端 echannel-agent-web 已构建（npm run build 通过）

  # ── 一、前端网关查看页摘除（S1-S2）──

  Scenario: S1 网关Tab与页面摘除
    Given 基线版本前端顶栏含"网关"Tab
    When 打开新版前端首页
    Then 顶栏仅含 对话/状态/需求/项目/字典 五个视图，无"网关"Tab
    And 源码中不存在 GatewayView.vue、gateway/health.ts、listGatewayRoutes、GATEWAY_ROUTES_PATH 引用

  Scenario: S2 网关僵尸接口下线
    When 请求 GET /api/v1/gateway/routes
    Then 返回 404（接口不再注册）
    When 请求 GET /api/v1/gateway/health/agent
    Then 返回 404（healthOne 已删除）
    When 请求 GET /api/v1/gateway/health
    Then 返回 200 且 targets 含 rdmp 与 agent 两个目标（探活不变）

  # ── 二、Agent 全局限流（S3-S6，对应 gateway-rate-limit spec）──

  Scenario: S3 阈值内请求正常转发
    Given 令牌桶满（服务刚启动或静置后）
    When 连续发起 10 个 /api/agent/api/v1/chat 请求
    Then 每个请求均转发至上游并返回上游响应（无 429）

  Scenario: S4 超限请求被 429 拒绝且响应体结构化
    Given 令牌桶已耗尽且未及补充
    When 发起 1 个 /api/agent/api/v1/chat 请求
    Then 返回 HTTP 429
    And 响应体为 JSON，code 为非零(4290)，message 含"请求过于频繁"
    And 响应体 traceId 与响应头 X-Trace-Id 一致

  Scenario: S5 令牌按速率恢复
    Given 令牌桶已耗尽
    When 等待 1 秒以上（按 refill-per-second=5 已补充令牌）
    Then 再次发起的 /api/agent 请求正常转发（非 429）

  Scenario: S6 限流仅作用 agent 路由
    Given agent 令牌桶已耗尽（请求已触发 429）
    When 发起 /api/rdmp/api/v1/requirements 请求与 GET /api/v1/gateway/health 请求
    Then 两请求均非 429（RDMP 与网关自有接口不受限流影响）

  # ── 三、前端请求超时与提示（S7-S9，对应 web-request-timeout spec）──

  Scenario: S7 默认超时中断与文案
    Given http.ts 默认超时 60 秒
    When 上游在超时窗口内无响应（模拟挂起）
    Then 请求被中止（AbortController 触发）
    And 抛出 ApiError(-1) 且 message 含"请求超时"

  Scenario: S8 chat 超时可覆盖
    Given client.ts 的 chat 调用 timeoutMs=180_000
    When 上游在第 70 秒返回
    Then 响应正常解析返回，未触发超时中断

  Scenario: S9 超时与429经既有错误气泡展示
    When 对话请求分别超时、收到 429
    Then ChatPanel 该轮助手消息以错误样式展示对应中文提示（超时文案 / "请求过于频繁，请稍后再试"）
    And 界面不出现无限转圈
