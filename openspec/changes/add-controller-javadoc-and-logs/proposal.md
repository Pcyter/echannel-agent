# Proposal: 给每个 Controller 补源码注释与必要日志

## Why

Controller 是 HTTP 契约的第一入口，但当前 11 个 `*Controller`（app 4、graph 2、rdmp 5）注释与日志参差不齐：`AdminController` 零 Javadoc，9 个类零日志调用，读代码无法直接判断某端点的路径、前置条件、错误码与副作用；排障时也只能靠 service 层日志与网关 `gateway.route` 反推入口上下文（如 `ConversationController` 的 400 标题非法、`RequirementWorkflowController` 的 `INVALID_DECISION` 都是静默返回）。此前 `add-comments-and-logging` 归档时 5.1/5.2 的 controller 注释任务未勾选，缺口仍在。

## What Changes

- **11 个 Controller 全量补齐源码注释**：每个类补类级 Javadoc（职责、路由前缀、依赖与边界）；每个 public 端点方法补方法级 Javadoc（HTTP 方法+路径、前置条件、成功结果、错误码/失败分支、副作用）；现有单行注释如与实现不符，以代码为准改写。注释只描述契约，不抄实现细节，不新增或改动任何端点、入参、响应与状态码。
- **补必要日志，不重复已有打点**：按「service 层已有事件日志则不重复、入口上下文或本地失败分支静默则补」的原则，用 `@Slf4j` 在缺失处补 `INFO`（入口/结果，带 `traceId`、动作、业务标识与结果）与 `WARN`（本地拒绝/降级分支，带原因与业务标识）；不加全局 Filter 或 AOP，不改 `GlobalExceptionHandler` 既有兜底日志。
- **遵循既有日志规约**：占位符 `{}`、异常对象作末参（A6-3）、`@Slf4j`（A6-4）、不打请求正文/提示词/口令/PII 原文（A6-5）、`traceId` 与全链一致（P4-1）；日志纯旁路，不改变响应（沿用 `ops-observability` 既有要求）。
- **范围边界**：仅 `controller/` 包下 11 个 `*Controller.java`；`a2a/`、`agui/` 下 3 个 `@RestController` 协议端点已有日志，不纳入；`GlobalExceptionHandler` 与 `controller/` 下的 DTO/record 不改行为（DTO 仅补必要的类级说明）。

## Capabilities

### New Capabilities

无。本次不引入新能力；注释属实现层源码契约，日志落在既有可观测性能力下。

### Modified Capabilities

- `ops-observability`: 新增「HTTP 入口层须有必要日志」要求——当端点入口上下文、本地拒绝或降级分支在 service/异常处理层无日志可查时，Controller 必须留下带 `traceId` 与业务标识的日志，且不得与 service 层同一业务事件重复刷屏。

## Impact

- **代码**：`echannel-agent-app/controller`（4 个）、`echannel-agent-graph/controller`（2 个）、`echannel-agent-rdmp/controller`（5 个），共 11 个类；按模块分三批提交，不改任何其他模块。
- **接口契约**：无端点增删、无入参/响应/错误码变化；唯一外部可观测变化是日志行增加。
- **日志量**：仅补缺口，预计每模块新增 5–15 条 INFO/WARN 打点；读查询高频端点只保留 `DEBUG` 或不打，避免 INFO 刷屏。
- **依赖**：无新增（Lombok `@Slf4j` 由父 pom 提供，logback `%mask` 与 `[%X{traceId}]` 已具备）。
- **规约正文**：`.claude/skills/dev-standards/SKILL.md` 零改动（A6-3/A6-4/A6-5 已覆盖写法）。
