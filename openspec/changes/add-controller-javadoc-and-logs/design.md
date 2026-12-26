# Design

## Context

动机见 `proposal.md - Why`，行为契约见 `specs/ops-observability/spec.md`。当前 11 个 `*Controller` 的实测盘点：

| 模块 | 类 | 类级 Javadoc | 端点 Javadoc | 现有日志调用 | 下游是否已有业务事件日志 |
| --- | --- | --- | --- | --- | --- |
| app | `AdminController` | 无 | 无 | 0 | `ApprovalService`/`ToolRegistry` 零日志 |
| app | `ChatController` | 有 | 无 | 0 | `ChatTurnOrchestrator` 有幂等/降级日志，无入口结果 |
| app | `ChatStreamController` | 有 | 无 | 1（WARN） | 同上 |
| app | `ConversationController` | 有 | 无 | 0 | `ConversationHistoryStore` 零日志；`rename` 本地 400 静默 |
| graph | `GraphViewerController` | 有 | 有 | 2（WARN） | `GraphViewQuery` 零日志；只读 |
| graph | `RequirementWorkflowController` | 有 | 有 | 0 | `ApprovalWorkflowService` 有部分异常日志，提交/决策成功无日志；`INVALID_DECISION` 400 静默 |
| rdmp | `RequirementController` | 有 | 有 | 0 | `RequirementService` 全事件已打点 |
| rdmp | `DictController` | 有 | 有 | 0 | `DictService` 全事件已打点 |
| rdmp | `CommentController` | 有 | 有 | 0 | `CommentService.create` 已打点 |
| rdmp | `HistoryController` | 有 | 无 | 0 | 直查 Mapper，零日志；只读 |
| rdmp | `StatsController` | 有（重复两句） | 无 | 0 | `StatsService` 零日志；只读 |

日志基础设施已具备：`config/logback-common.xml` 提供 `%mask`、`[%X{traceId}]`、按天滚动；app/rdmp 的 `GlobalExceptionHandler` 已覆盖未预期异常与业务异常（rdmp 还含 `request.invalid`/`request.rejected` WARN）。因此本变更是**补入口层缺口**，不是搭日志框架或加统一拦截器。

## Goals / Non-Goals

**Goals**

- 读任一 Controller 的源码即可知道每个端点的路径、前置条件、结果、错误码与副作用，无需反查 `spec.md` 或前端。
- 入口上下文、本地拒绝/降级分支在日志中可凭 `traceId` 与业务标识检索到；与 service 层既有事件不重复。
- 注释与日志都不改变任何 HTTP 契约。

**Non-Goals**

- 不改 `GlobalExceptionHandler`、service、mapper、DTO 记录的行为；不加 `@ControllerAdvice`、Filter 或 AOP 统一日志。
- 不改 `a2a/`、`agui/` 下 3 个 `@RestController` 协议端点（已有日志，且属协议适配层）。
- 不新增日志依赖、不新增配置项、不改 `dev-standards` 正文。

## Decisions

### D1 注释采用「类级契约 + 方法级契约」固定模板，只描述可观察契约

类级 Javadoc 写职责、路由前缀、依赖与读写边界；每个 public 端点方法写「HTTP 方法 + 路径、前置条件、成功结果、错误码/失败分支、副作用（写库/留痕/幂等）」。已有单行注释（如 `RequirementController` 的 `U05 创建需求`）保留编号并补全契约要素，不推倒重写；与实现不符的以代码为准改写（例如 `StatsController` 类级两行重复描述合并为一行）。

- 理由：现有注释间距大（有的只有用例编号如 `O01`），新成员无法据此判断边界；固定模板让评审可以逐项核对。
- 备选：生成 OpenAPI `@Operation` 注解 → 否决：会引入依赖并改变对外文档生成链路，超出"源码注释"范围。

### D2 日志按「下游已打点则不重复」的互补矩阵逐类落地

| 类 | 补什么 | 级别 / 事件 | 不补什么 |
| --- | --- | --- | --- |
| `AdminController` | 审批提交与决策 | `INFO admin.approval.submit` / `admin.approval.decide`，含 `traceId`、审批 id、动作/状态、操作人、结果 | `/tools`、`/health/summary` 只读，至多 `DEBUG` |
| `ChatController` | 同步对话入口结果 | `INFO chat.sync`，含 `traceId`、`sessionId`、`taskId`、幂等标志、结果状态与耗时 | 不重复编排器的幂等命中/降级 WARN |
| `ChatStreamController` | 流式接入与缓存命中 | `INFO chat.stream`，含 `traceId`、`taskId`、是否缓存命中；保留既有异常 WARN | 不逐帧打日志 |
| `ConversationController` | 重命名/删除结果、空标题 400 | 写操作 `INFO conversation.rename/delete`（`sessionId`、`userId`）；400 分支 `WARN conversation.rename.invalid` | 列表/详情查询不打 INFO |
| `GraphViewerController` | 仅补方法 Javadoc | 保留既有 2 条 WARN | 只读查询不补 INFO |
| `RequirementWorkflowController` | 提交/决策结果与非法决策 | `INFO workflow.submit/decide`（`workflowId`、决策、状态、`traceId`）；`WARN workflow.decision.invalid` | 不重复 `ApprovalWorkflowService` 的恢复失败 WARN |
| `RequirementController` / `DictController` / `CommentController` | 仅补注释与核对 | 无新增日志 | service 层已覆盖全部写事件，禁止同义重复 |
| `HistoryController` / `StatsController` | 仅补方法 Javadoc | 至多 `DEBUG` 记录查询条件与条数 | 只读统计/历史不打 INFO |

- 理由：rdmp 的 `RequirementService`/`DictService`/`CommentService` 已在 `add-comments-and-logging` 打齐事件日志，入口再打一条同义 `INFO` 会让按 `traceId` 检索出现双份噪声；而 app/graph 的审批与对话入口此前是盲区。
- `traceId` 取值按模块既有口径：app 用 `TraceContext.traceIdOr("-")`（同请求其它日志一致），graph 用请求头 `X-Trace-Id`（与 `GraphViewerController` 一致），rdmp 依赖 logback `[%X{traceId}]` MDC 自动输出，日志消息里不重复拼 `traceId` 字段。
- 备选：写一个全局 `ControllerLogFilter` 对所有请求打 `method/path/status/costMs` → 否决：与网关 `gateway.route` 重复，且无法满足"本地拒绝分支带业务标识"的要求。

### D3 日志写法沿用 A6 系列，禁止正文与 PII

新增 logger 一律 `@Slf4j`（A6-4），用 `{}` 占位符（A6-3），异常对象作末参；只记 `traceId`、业务标识、动作、状态、条数、耗时与原因，**不打请求体、标题/内容原文、审批意见全文、口令或手机号**（A6-5）。审批/评论相关入参只记 id、长度或字段名。所有新增日志都是在正常代码路径上追加一行，不改变分支、返回值与事务边界（沿用 `ops-observability`「日志行为不改变业务结果」）。

## Risks / Trade-offs

- **注释与实现漂移** → 缓解：每条方法 Javadoc 对照实际 `@RequestMapping`、校验注解、异常路径逐项核对，在任务中列明核对清单；注释写契约不写实现细节，降低漂移面。
- **入口与 service 日志重复** → 缓解：按 D2 矩阵逐类落地，验收时按 `traceId` 检索一次写请求，确认同一业务事件仅一条结果日志。
- **`@Slf4j` 与既有构造器/测试冲突** → 缓解：Lombok 已由父 pom 提供且同模块已有 `@Slf4j` 用例（`ChatStreamController`、`GraphViewerController`），不改构造器签名；测试构造器保持可见性不变。
- **日志刷屏** → 缓解：高频只读端点不打 INFO，写操作每请求 1 条；全量构建与冒烟后抽查日志行数。

## Migration Plan

按模块分三批提交，每批独立可回滚：

1. 批 1：`echannel-agent-app` 4 个 Controller（注释 + 入口/拒绝日志）
2. 批 2：`echannel-agent-graph` 2 个 Controller（注释 + 入口/拒绝日志）
3. 批 3：`echannel-agent-rdmp` 5 个 Controller（注释补齐 + 核对无需新增日志）

每批执行 `mvn -o -llr -pl <module> -am test`；三批完成后跑一次 `mvn -o -llr clean test` 与 `scripts/e2e-smoke.ps1`，并按 `traceId` 抽查一次写请求日志。回滚：单批 `git revert` 即可，无配置/数据迁移。
