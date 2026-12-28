# Proposal: 按 dev-standards v1.0.5 审核现有代码 / 目录 / 架构并整改阻断项

## Why

按 `.claude/skills/dev-standards/SKILL.md`（v1.0.5）对全仓 9 个模块做了一次逐条核对（判定口径：`## 怎么用` 的【强制】= 违反即缺陷）。实测结果是"大面积合规、少数几处真缺陷"，但每一处都踩在红线上：

- **模型通道有 3 个没配超时**——`AgnesRawModelGateway.java:26`、`DashScopeRawModelGateway.java:34`、`OllamaRawModelGateway.java:31` 都是裸 `RestClient.builder().baseUrl(...).build()`，而同一模块第 4 个通道 `NewlandRawModelGateway.java:49-54` 已用 `HttpClient` 显式配了连接超时。这正是 `P2-4` 点名的缺陷（`ARCHITECTURE.md §4 已知问题 3`）：上游不响应时请求会挂到容器超时，SSE 场景下表现为"界面一直转圈、日志没有任何失败记录"。
- **模型通道出站不带 `X-Trace-Id`**——全仓 grep `X-Trace-Id` 在 `echannel-agent-model` 模块零命中（A2A 客户端 `HttpJsonRpcA2aClient.java:99`、`RdmpClient.java:120/132` 都带了）。`P4-5` 把"模型通道"明确列入必须带追踪头的清单，缺失导致模型侧失败无法与网关 traceId 对齐。
- **rdmp 兜底 500 把异常类名回给前端**——`GlobalExceptionHandler.java:70` 的 message 拼了 `e.getClass().getSimpleName()`，`P4-3` 明确禁输出异常类名。同模块 app 的 `GlobalExceptionHandler.java:81-83` 写的是固定中文，两边口径已经不一致。
- **共享配置里留着明文默认口令**——`echannel-agent-config/src/main/resources/config/datasource.yml:15` 为 `${RDMP_DB_PASSWORD:123456}`，`P6-2` 禁止把本地口令写进 `application*.yml`（此处为被各服务 include 的共享 yml，风险面更大）。
- **网关上游地址写死**——`echannel-agent-gateway/src/main/resources/application.yml:19/29/38/47` 四条 route 全是 `http://localhost:808x`，而同类的 `RDMP_BASE_URL`、`A2A_RUNTIME_URL` 在 app/runtime 都用了 `${ENV:default}` 占位，`P6-2`/`B1` 的口径在网关这一步断了。
- **runtime 模块冒用 app 的包名**——`echannel-agent-runtime` 27 个类里 22 个在 `com.nxch.agent.app.*` 下（`config`/`conversation`/`dialogue`/`rdmp`/`session`），只有 5 个在 `com.nxch.agent.runtime.*`；`com.nxch.agent.common.config` 这个包在 app 与 runtime 两个模块里各有一半（app 侧 `StartupInfoPrinter`）。包名不再表示模块归属，`P1-1` 的分层边界在代码里读不出来。

现在做，是因为 `add-gateway-observability` 正在改网关与日志声明，两件事同处一条链路上；如果先归档那个变更再单独整改，网关 yml 与日志口径要各改两次。

## What Changes

- **模型通道补齐连接/读取超时**：`agnes`/`dashscope`/`ollama` 三个通道改为经一个共享的 request-factory 工厂构造 `RestClient`，超时从 `agent.model.<channel>.timeout-ms`（连接）/`read-timeout-ms`（读取）读取，缺省值与 Newland 现有口径对齐；**不改** `/messages`、`/chat/completions` 等路径与请求体。超时表现为已有的 `ModelInvocationException`，用户侧文案沿用 `qa-conversation-copy` 的「平台暂时不可用」分类，不新增对外文案。
- **模型通道出站补 `X-Trace-Id`**：四个通道统一从 `TraceContext` 取 traceId（无则 `-`），作为请求头随出站请求发出；不改任何鉴权头。
- **rdmp 兜底 500 文案固定**：`GlobalExceptionHandler` 的 `Exception` 分支改为固定中文（与 app 模块同口径），异常类名只留在服务端 `log.error` 的堆栈里。
- **共享配置去掉明文口令默认值**：`datasource.yml` 的 `password` 改为无默认值的 `${RDMP_DB_PASSWORD}`，并补一行注释说明"缺失即启动失败"是预期行为；同步 `scripts/` 下本地启动脚本与 `docs/` 的启动说明，避免本地起不来。**属 `P6-3` 人工确认范围**：改动需在 PR 里点名确认。
- **网关上游地址改为环境变量占位**：四条 route 的 `uri` 改为 `${GATEWAY_ROUTE_RDMP_URI:http://localhost:8084}` 形式（缺省值保持现在的本地地址，不改变单机启动体验），并在 yml 注释写明缺省值与用途。**属 `P6-3` 人工确认范围**。
- **runtime 模块包名归位**：22 个类从 `com.nxch.agent.app.*` 迁到 `com.nxch.agent.runtime.*`（`config`/`conversation`/`dialogue`/`rdmp`/`session` 五个子包保持同名），`app` 模块不再与 runtime 共享任何包；同步测试 import 与 `@ConfigurationProperties` 的类引用。**只改包名，不改类名、不改 Bean 名、不改配置前缀**。
- **不改规约正文**：`.claude/skills/dev-standards/SKILL.md` 本次零改动（A2-1/A2-2/P8/A6-4 与 v1.0.6 归 `add-gateway-observability`；如需为"模块↔包名一致"补一条 `P1` 条款，待 v1.0.6 落地后另开变更，避免两个变更同时改同一份正文）。

## Capabilities

### New Capabilities

无。本次整改不引入新能力：超时、追踪头、错误文案分别落在既有能力规格下，配置与包结构属实现层约束，不产生对外行为契约。

### Modified Capabilities

- `model-channel-output-integrity`：新增"通道必须配置连接与读取超时，超时以既有失败分类呈现而非无限等待"的要求。
- `ops-observability`：新增"出站调用（含模型通道）必须携带链路标识，使上游记录能与本轮 `traceId` 对齐"的要求——现有"日志可串成一次业务全链"只覆盖本服务内的同一请求，跨到模型侧就断了。
- `rdmp-requirement-management`：新增"未预期异常响应用固定可读中文，不得含异常类名、堆栈或内部实现细节"的要求。

## Impact

- **代码**：`echannel-agent-model`（4 个通道 + 新增 request-factory 装配类）、`echannel-agent-rdmp`（1 个 `GlobalExceptionHandler`）、`echannel-agent-runtime`（22 个类的包声明与相关 import）、`echannel-agent-config`（`datasource.yml`）、`echannel-agent-gateway`（`application.yml` 四条 route）。
- **接口契约**：无端点增删；rdmp 500 的 `message` 文本变化（由"服务内部错误: XxxException"改为固定中文），`code` 仍为 500；429/404 行为不变。
- **配置**：新增 `agent.model.{agnes,dashscope,ollama}.timeout-ms`/`read-timeout-ms`（均有缺省，不配等价于现状+超时）；`RDMP_DB_PASSWORD` 由"可缺省"变为"生产必须显式给出"；`GATEWAY_ROUTE_*_URI` 为可选覆盖。
- **部署**：生产 profile 若依赖 `datasource.yml` 的 123456 默认值，本次会启动失败——这是 `P6-1` 要求的预期结果，需在发布说明中写明。
- **文档**：`docs/ARCHITECTURE.md §4 已知问题 3`（无超时的 `RestClient`）在本变更后不再成立，需同步改状态；本地启动说明补两个必需环境变量。
- **不在本次范围**：`@Slf4j` 23 处迁移、规约 v1.0.6（归 `add-gateway-observability`）；网关日志批 1 的未提交改动；【推荐】/【参考】级偏离（本次逐条核对无阻断，观察项记在 `design.md`）。
