# Tasks

## 1. 批 1：app 4 个 Controller（注释 + 入口/拒绝日志）

- [x] 1.1 `AdminController` 补类级 Javadoc（职责、`/api/v1/admin` 前缀、依赖与只读/写边界）及 `tools`/`pendingApprovals`/`submitApproval`/`decide`/`summary` 五个端点方法 Javadoc（HTTP 方法+路径、前置条件、结果、审批状态约束）；加 `@Slf4j`，在 `submitApproval` 与 `decide` 各补一条 `INFO`（`traceId`、审批 id、动作/状态、操作人、结果），不打审批意见正文。验证：`grep -c '/\*\*'` 覆盖类与 5 个端点；`mvn -o -llr -pl echannel-agent-app -am test` 全绿，新增 ListAppender 断言审批决策日志含 id 与状态且不含 `comment` 原文
- [x] 1.2 `ChatController` 补 `chat` 与测试构造器方法 Javadoc（同步入口、幂等头 `X-Task-Id` 语义、与流式入口共用编排器）；在 `chat` 入口补一条 `INFO chat.sync`（`traceId`、`sessionId`、`taskId`、幂等标志、结果状态、耗时），不重复编排器的幂等命中/降级 WARN。验证：既有 `ChatController` 相关单测全绿，新增断言日志含 `traceId` 与幂等标志、响应不变
- [x] 1.3 `ChatStreamController` 补 `stream` 方法 Javadoc（SSE 帧类型、心跳、缓存命中与 `error` 帧边界）；补一条 `INFO chat.stream`（`traceId`、`taskId`、是否缓存命中），保留既有异常 WARN，不逐帧打日志。验证：既有流式单测全绿，缓存命中路径单测断言补一条 `INFO` 且无 `error` 帧
- [x] 1.4 `ConversationController` 补 4 个端点方法 Javadoc（用户隔离口径、分页/标题约束、404/400 分支）；`rename`/`delete` 补 `INFO`（`sessionId`、`userId`、结果），`rename` 空标题 400 分支补 `WARN`（含 `sessionId` 与原因），列表/详情不打 INFO。验证：新增单测断言空标题 400 时产生一条 `WARN` 且响应体与改前一致；`mvn -o -llr -pl echannel-agent-app -am test` 全绿
- [x] 1.5 批 1 独立提交。验证：`git show --stat` 只含 `echannel-agent-app/src/main/java/com/nxch/agent/app/controller/` 下 4 个类及对应测试

## 2. 批 2：graph 2 个 Controller（注释 + 入口/拒绝日志）

- [x] 2.1 `RequirementWorkflowController` 补 `submit`/`view`/`decide` 方法 Javadoc（人工中断点、决策枚举、非法决策 400、入参记录语义）；加 `@Slf4j`，`submit`/`decide` 补 `INFO`（`workflowId`、动作/决策、状态、`traceId`），`INVALID_DECISION` 分支补 `WARN`（`workflowId`、非法值、`traceId`），不重复 `ApprovalWorkflowService` 的恢复失败 WARN。验证：新增单测断言非法决策返回 400 与原文提示且产生一条 `WARN`；`mvn -o -llr -pl echannel-agent-graph -am test` 全绿
- [x] 2.2 `GraphViewerController` 补 `diagram`/`trace` 方法 Javadoc 的契约要素（只读边界、`type` 取值、错误码 1011/1012、未知实例返回空数组）；保留既有 2 条 WARN，不新增 INFO。验证：既有单测全绿，`grep -c 'log\.'` 仍为 2
- [x] 2.3 批 2 独立提交。验证：`git show --stat` 只含 `echannel-agent-graph` 的 2 个 Controller 及对应测试

## 3. 批 3：rdmp 5 个 Controller（注释补齐，不重复打点）

- [x] 3.1 `RequirementController`、`DictController`、`CommentController` 按 D1 模板补齐全部端点方法 Javadoc（HTTP 方法+路径、前置条件、错误码集合如 1001/1005/1006/1007/1009/1010、写库与历史留痕副作用），核对现有单行注释与实现一致；按 D2 零新增日志。验证：`grep -c '/\*\*'` 每文件 ≥ 类与端点数之和；`grep -rn 'log\.' echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/controller` 仅命中 `GlobalExceptionHandler`
- [x] 3.2 `HistoryController`、`StatsController` 补端点方法 Javadoc（历史不校验需求 deleted 的审计口径；统计为全局 8 状态含 0 值、不接受维度入参），合并 `StatsController` 类级重复描述；只读端点不打 INFO。验证：`mvn -o -llr -pl echannel-agent-rdmp -am test` 全绿，端点清单与改前逐字一致
- [x] 3.3 批 3 独立提交。验证：`git show --stat` 只含 `echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/controller/` 下 5 个类

## 4. 集成回归

- [x] 4.1 全量构建：`mvn -o -llr clean test`、`mvn -o -llr -DskipTests package`。验证：BUILD SUCCESS，用例数与基线 `266` 持平（含新增日志断言用例）
- [x] 4.2 冒烟：`scripts/e2e-smoke.ps1`。验证：五进程由 `demo-up.ps1 -SkipBuild` 拉起后输出 `smoke passed`
- [x] 4.3 日志实测：按 `traceId` 各检索一次需求创建（service 已打点）与一次对话重命名空标题 400。验证：前者仅一条业务事件结果日志、无同义入口重复；后者有一条 `WARN` 含 `sessionId` 与原因；两类日志均不含请求正文、PII 或令牌，响应与改前一致

## Workflow follow-up

- 评审通过后执行 `openspec archive add-controller-javadoc-and-logs`，归档前确认 `openspec/specs/ops-observability/spec.md` 已同步「HTTP 入口层须有必要日志」要求。
