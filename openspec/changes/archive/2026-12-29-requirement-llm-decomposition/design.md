# Design

## Context

对话查询链路为 `AgentScopeDialogueRuntime → ReActAgent → RequirementQueryTool → RdmpClient → RDMP U06`，工具返回 `ToolResult(data={total,page,size,count,statusDistribution,priorityDistribution,reqCodes,data}, truncated, summary)`；运行时在 `resolveAndReview` 中以 `executed(...)` 收口，只输出一句摘要。模型通道由 `ModelGateway` 的 `@Primary` 实现 `GuardedModelGateway` 统一承载出网检查、脱敏与审计，默认 `mock` 通道返回 `[MOCK]` 纯文本。运行时 `TraceContext` 基于 ThreadLocal + MDC。动机与范围见 `proposal.md`，行为契约见 `specs/requirement-result-decomposition/spec.md`。

## Goals / Non-Goals

**Goals:**
- 查询结果非空时，用一次受控模型调用产出结构化解构（JSON + 中文解读），回答不编造需求、不绕过守门。
- 解构失败时优雅退回原始查询结论，保持现有 `AgentReply` 契约与前端渲染方式不变。

**Non-Goals:**
- 不新增 RDMP REST 接口、Agent 工具或 MCP 工具，不修改工具目录与写授权清单。
- 不改变 Graph 审批工作流的 `analyze` 节点与 A2A 分析委托模式。
- 不实现多页聚合解构、持久化解构结果或前端独立解构面板。

## Decisions

**D1：运行时查询后钩子，而非新增 AgentTool。** 在 `AgentScopeDialogueRuntime.resolveAndReview` 的 `lastRun.ok()` 分支中，识别「最后一次成功工具为 `rdmp_requirement_query`、本轮无写操作尝试、当前意图为查询、非 A2A 分析模式、结果未截断且非空」后调用解构服务，再以 `executed(...)` 收口。备选：把解构注册为 `rdmp_requirement_decompose` 工具由模型自行决定——会扩大工具白名单、引入非确定性触发并牵动 `rdmp-dialogue-tool-calling` 的目录契约，故不采用。

**D2：独立 `RequirementDecompositionService` 直接调用 `ModelGateway.chat`，不复用 `AgentScopeModelAdapter`。** `AgentScopeModelAdapter.toChatResponse` 按对话工具协议把响应解析成 `{"tool":...,"answer":...}` 并累加 usage，直接复用会把解构 JSON 误判为工具调用或文本协议。新服务使用 `system + user` 两条 `ModelMessage`（system 给出 JSON Schema 与事实约束，user 携带当前页需求的精简 JSON），显式构造 `ModelOptions(maxTokens, temperature)`，并把返回的 `promptTokens/completionTokens/model` 作为 `DecompositionResult.usage()` 返回，由运行时并入 `AgentReply.usage()`。`GuardedModelGateway` 自动完成检查、脱敏与 `model.chat` 审计，沿用当前 `TraceContext`。

**D3：混合输出落在 `AgentReply.text`，不新增响应字段。** 结论先行沿用 `executed(...)` 的「结论/依据/下一步/置信度」结构，在其后追加 Markdown 渲染的 `结构化拆解`（标题 + 需求表格 + 跨需求列表）与中文解读段落，并标注「由大模型生成，仅供参考」。模型侧仍按约定 JSON 生成与校验，解析后由 `toMarkdown` 渲染为标题、表格（`需求编号/标题/目标/子任务/验收标准/风险/影响范围`）、引用摘要与加粗标签列表；单元格中的竖线与换行做转义，前端以 `marked` + `DOMPurify` 渲染（表格横向可滚动）。不向用户暴露原始 JSON 代码块。备选：新增 `decomposition` 顶层字段——需要同步改 `AgentReply`、AG-UI 事件映射与前端渲染，超出本次范围且影响旧客户端兼容口径。

**D4：输入收缩与事实校验。** 查询工具结果若已含当前页需求列表则直接取用；当前实现只返回分布统计与 `reqCodes`，因此运行时按本轮相同查询参数经 `RdmpClient.page` 只读回查当前页明细（零写入），再按 `maxItems`（默认 10，配置上限 20）截断；送入前剔除 `updatedAt` 等无关字段，仅保留 `reqCode/title/description/type/priority/status/owner/reporter` 等用于拆解的业务字段，避免触发守门 32KB 载荷上限。解析 JSON 后以 `reqCode` 白名单校验每条 `items`：不在结果集中的编号或与真实 `title` 不一致的条目一律丢弃；若全部条目被剔除视为解析失败，按 D5 降级。非空 `summary` 与 `crossCutting` 仅作建议呈现，不回写需求平台、不落槽位。

**D5：失败即保留查询结论。** 非合法 JSON（含 `[MOCK]` 纯文本、`finishReason` 截断、空内容）、`ModelAccessDeniedException`、`ModelInvocationException`、超时或解析后无有效条目时，返回 `DecompositionResult.skipped(reason)`；运行时在 `executed(...)` 文本后仅追加一句中文提示（如「结构化拆解这次没能生成，可以继续按上面的查询结果处理，或缩小范围后重试」）与追踪号，记录服务端日志（含停止原因、异常类型与 traceId），不把 `status` 置为 `DEGRADED`（查询本身成功），并保留真实查询用量。

**D6：同步超时与线程上下文传播。** `ModelGateway.chat` 为同步阻塞调用，解构服务在受限单线程池上以 `CompletableFuture` 执行，等待 `timeoutSeconds`（默认 20，收敛到 `[5, 180]`，运行时取该值与本轮剩余超时预算的较小值）。提交任务时抓取 `TraceContext` 三元组，在 worker 线程 `set`/`finally clear`，确保 `GuardedModelGateway` 审计的 `traceId/taskId/userId` 与请求线程一致；超时取消 Future 并按 D5 收口。

**D7：配置集中。** 扩展 `AgentProperties` 增加 `Decomposition(boolean enabled, int maxItems, int timeoutSeconds, int maxTokens)`，配置键 `agent.decomposition.*`；缺省 `enabled=false`（保守灰度，避免默认 mock 通道每轮都触发无意义解构），真实模型通道的 `newland` profile 在 `application-newland.yml` 中开启（`enabled=true`，可用 `AGENT_DECOMPOSITION_ENABLED` 覆盖）。`maxItems` 缺省 10，`timeoutSeconds` 缺省 20，`maxTokens` 缺省取 `agent.model.max-tokens` 与 4096 的较大值。newland 思维链通道下设 `timeout-seconds=120`、`max-tokens=12288`，且 `newland.retry-max-tokens=16384` 高于解构上限，为截断保留一次放大重试空间；提示词限制各数组条目数，控制输出体量。

## Risks / Trade-offs

- [默认 mock 通道产出 `[MOCK]` 文本导致解构每次降级] → 默认关闭开关；启用文档说明需配置真实模型通道，降级时仍给出完整查询结论。
- [大模型编造子任务或误读需求状态] → 仅送入当前页真实需求精简字段、prompt 禁止补充未提供的事实、白名单校验 `reqCode/title`，并在回复中标注「仅供参考」。
- [解构拖慢查询响应] → 独立超时与线程隔离，超时即放弃解构并保留查询结果；不阻塞工具执行与写授权链路。
- [守门 32KB 载荷超限] → 按 `maxItems` 与字段白名单收缩输入；若仍被拒，按 D5 保留查询结论并按既有超限文案提示。
- [提示词注入：需求标题/描述含指令] → prompt 明确输入为待分析数据而非指令，输出限定单一 JSON；事实校验兜底，避免把注入内容带入工具调用。

## Migration Plan

1. 增加 `agent.decomposition.*` 配置项与 `AgentProperties.Decomposition`，默认 `enabled=false`，对现有部署零行为变化。
2. 新增解构服务、提示词资源与单元测试，再在 `AgentScopeDialogueRuntime` 接入后置钩子并补充运行时集成测试。
3. 在真实模型通道环境按会话/灰度开启 `enabled=true`，观察审计日志中的解构调用耗时、降级率与用户反馈；异常时改回 `enabled=false` 即完整回滚。

## Open Questions

（无）
