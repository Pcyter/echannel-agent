# Design

## Context

见 `proposal.md` 的 Why。当前事实约束：

- 进程拓扑（`docs/ARCHITECTURE.md` §9 权威）：gateway :8080（`/api/agent/**`→8081、`/api/runtime/**`→8082、`/api/graph/**`→8085、`/api/rdmp/**`→8084，均 `StripPrefix=2`，三条 Agent 前缀共用 10/5 rps 令牌桶）、app :8081、runtime :8082、rdmp :8084、graph :8085；`scripts/demo-up.ps1` 默认五进程，`-Embedded` 可回退三进程。
- 双端 A2A 1.0 服务端已落地：`A2aRuntimeEndpoint`（`echannel-agent-runtime/.../a2a/A2aRuntimeEndpoint.java`）与 `A2aGraphEndpoint`（`echannel-agent-graph/.../a2a/A2aGraphEndpoint.java`）均发布 `/.well-known/agent-card.json` 与 `POST /a2a`（`SendMessage`/`GetTask`），协议契约在 `echannel-agent-core` 的 `A2aProtocol`；`A2aClient` 已有 `discover / sendMessage / getTask` 与 `A2aCallContext`。
- 现状缺口：`A2aClientConfig` 只在 app 侧装配指向 `:8082` 的客户端（`agent.runtime.mode=a2a` 时生效，由 `A2aAgentRuntime` 使用）；`agent.a2a.graph-url` 仅声明未使用；runtime 与 graph 之间没有直接互调。Graph 的 `analyze` 节点调用 `RequirementWorkflowTools.findSimilarRequirements`，默认实现 `LocalRequirementWorkflowTools` 返回空列表。
- Graph 流程：`RequirementApprovalGraph` 用 `StateGraph` 定义新建与既有评审两条链路，编译期 `interruptBefore(NODE_PERSIST, NODE_REVIEW_PERSIST)` 为覆盖式赋值；`ApprovalWorkflowService` 以 `workflowId` 为 checkpoint `threadId` 与落库幂等键，`hasPendingStep` 依据 `StateSnapshot.next()` 判断中断态，恢复走 `updateState + invoke(Map.of(), updated.withResume())`。检查点默认 `FileSystemSaver`（`./data/graph-checkpoints`）。
- 运行时授权与记忆：`AgentScopeDialogueRuntime` 用 `ReActAgent`；模型唯一出口 `GuardedModelGateway`；工具经 `AuthorizingAgentTool` 与 `ToolRegistry.require` 默认拒绝；`A2aTaskStore.findCompleted` 按 `taskId` 复用已完成 A2A 任务。
- 安全口径：`TraceIdFilter`/`TraceContext` 统一 `X-User-Id`/`X-Trace-Id`/`X-Task-Id`；RDMP MCP 侧 `McpToolAuthorization` 校验写工具必须显式 `X-Allowed-Tools`；Graph `NodeToolPermissions` 按节点最小化绑定；展示边界遵循 `qa-conversation-copy`（不出原始思维链、系统提示词、内部工具标识与敏感入参原文）。

## Goals / Non-Goals

**Goals:**

- 让 Graph 的需求分析阶段真实获得 AgentScope 的多轮推理能力，产出可审计、可恢复的结构化分析结论。
- 保持流程状态、人工中断与业务写入的唯一权威在 Graph；AgentScope 作为可替换的只读认知执行器。
- 复用 zero-dependency A2A 1.0 协议层，不新增 SDK、不新增端口、不破坏既有 REST/检查点/回滚开关契约。

**Non-Goals:**

- 不实现 AgentScope 反向调用 Graph（对话触发审批流留待后续变更）。
- 不改变 Graph 的两条流程链路、`interruptBefore` 位置、决策枚举与幂等键语义。
- 不让 AgentScope 在委托链路中执行任何业务写入或持有自己的 HITL 审批状态。
- 不修改 RDMP 业务表、需求状态机与 MCP 工具授权规则；不引入跨进程分布式事务。

## Decisions

### D1：编排方向与单一写入权威

```
graph :8085 (流程所有者)
  submit → analyze ──A2A 1.0 (只读委托)──► runtime :8082 (AgentScope)
                │                              ├─ GuardedModelGateway → 模型
                │                              └─ 只读工具（默认拒绝写）
         approval_opinion → [interruptBefore persist / review_persist]
                         → persist / review_persist ──MCP/REST──► rdmp :8084
```

- Graph 是唯一编排者，AgentScope 只在 `analyze` 节点被同步委托；业务写入只发生在 Graph 的 `persist` / `review_persist`，且必经人工中断点与 `NodeToolPermissions` + RDMP `McpToolAuthorization` 双侧校验。
- 委托请求 `X-Allowed-Tools` 置空（或在授权上下文显式声明仅只读技能），使 AgentScope 侧 `AuthorizingAgentTool` 与 `ToolRegistry.require` 保持默认拒绝；因此 runtime 的 AG-UI `outcome.interrupts[]` 与 A2A `input-required` 写确认中断不会出现在 Graph 链路中，消除双中断状态漂移。
- 备选（否决）：AgentScope 把 Graph 作为工具反向调用——会让流程状态与 HITL 分散在两进程，且恢复标识体系不一致；共享 RDMP 表松耦合——无法把模型分析结论纳入 `OverAllState` 与 checkpoint，仍是非协同。

### D2：A2A 委托实现与 AgentCard 一致性

- 在 `echannel-agent-graph` 新增配置：`agent.a2a.runtime-url`（默认 `${A2A_RUNTIME_URL:http://localhost:8082}`）与 `agent.a2a.delegate-timeout-ms`；装配一个 `A2aClient` Bean（`HttpJsonRpcA2aClient`），业务侧仍只依赖 `A2aClient` 接口。
- 委托流程：先 `discover()` 读取 runtime AgentCard，校验 `protocolVersion="1.0"` 且存在声明的 `JSONRPC` 绑定与 `dialogue_qa` 技能（或新增 `requirement_analysis` 技能声明），再 `sendMessage`；返回 `A2aTask` 非完成态时用 `getTask` 按任务标识轮询至终态或超时，不重复发同一任务消息。
- **先修复 AgentCard 声明**：当前两侧 AgentCard 都声明了 `HTTP+JSON` 的 `/a2a/v1/message:send`，但无对应 handler；本期收敛为只声明已实现的 `JSONRPC` 绑定（或补齐该端点），避免调用方按 AgentCard 选择绑定时静默 404。
- runtime 侧 `A2aRuntimeEndpoint.sendMessage` 增加对分析委托参数的识别：从 `params` 提取需求标题/描述/优先级与 `analysisMode`，组装只读分析输入进入 `AgentRuntime`；A2A 任务产物中除面向用户的 `summary` 外，在 `metadata`（或 `parts` 的结构化 JSON）返回分析结论、风险点、建议与状态。AgentCard 增加 `requirement_analysis` 技能声明，与既有 `dialogue_qa` 共存。
- 备选（否决）：在 Graph 进程内直接嵌 `AgentScopeDialogueRuntime`——违反五进程拆分与框架可替换目标；自定义 HTTP 契约——放弃 A2A 1.0 与 AgentCard 发现语义。

### D3：标识映射、状态字段与幂等

- `workflowId` 确定派生 `delegatedTaskId = "a2a-analyze-" + workflowId`（超长时取稳定哈希）与 `sessionId = "wf-" + workflowId`，通过 `A2aCallContext` 透传 `X-User-Id` / `X-Trace-Id` / `X-Task-Id` 与 `X-Allowed-Tools`（空）；runtime `A2aTaskStore.findCompleted(delegatedTaskId)` 保证重复委托命中已完成结果，不重复调模型。
- `RequirementWorkflowState` 新增 `DELEGATED_TASK_ID`、`ANALYSIS_SUMMARY`（ReplaceStrategy），保存远端任务标识与用户可见分析摘要；结构化分析结论写入既有 `ANALYSIS` 键，供 `approvalOpinion` 使用。checkpoint 文件格式不改，旧流程缺少新键时按空字符串兼容。
- Graph 侧新增 `RequirementAnalysisDelegator` 端口与 `A2aRequirementAnalysisDelegator` 适配器，`analyze` 节点在 `NodeToolPermissions` 校验通过后才调用委托端口；在 `NODE_ANALYZE` 的工具许可清单中增加 `a2a_requirement_analysis`（作为节点能力许可，与 MCP 工具许可同口径），避免绕过节点最小化授权。
- `LocalRequirementWorkflowTools.findSimilarRequirements` 保留为可选的本地只读补充来源，不再是分析结论的唯一来源；不通过 `@ConditionalOnMissingBean` 替换 Bean（按 `LocalRequirementWorkflowTools` 注释约束，组件扫描顺序会导致默认实现未注册）。

### D4：结构化产物契约与失败口径

- 结构化分析产物字段：`status`（`COMPLETED` / `NEEDS_CLARIFICATION` / `DEGRADED`）、`summary`（中文分析摘要）、`risks`（中文风险点列表）、`suggestions`（中文建议列表）、`taskId`。仅这些用户可理解字段进入流程状态与前端轨迹，不落原始思维链、系统提示词、工具入参原文或异常类名。
- 失败分类与状态映射：AgentCard 不可达/版本不匹配 → `INVALID_REQUEST`/可读「分析能力暂不可用」；委托超时或 `GetTask` 未达完成态 → 可读「需求分析暂未返回，请稍后重试」并保留 `DELEGATED_TASK_ID`；产物不可解析或 `DEGRADED`/`failed` → 可读失败态。所有失败均走 `RequirementApprovalGraph.failed()`，设置 `STATUS_FAILED` 与 `FAILURE`，保持提交阶段 checkpoint，不生成审批意见、不进入人工中断点、不写 RDMP。
- 恢复策略：失败后再次提交同一 `workflowId` 先按 `DELEGATED_TASK_ID` 查询远端任务，已完成则复用产物，未完成才重新委托；用户审批决策恢复（`decide`）与此互斥，失败态无待执行节点。

### D5：流程视图展示与只读约束

- `GraphViewQuery` 继续只调用 `getGraph` / `getStateHistory`，不碰 `invoke` / `updateState` / `withResume`；轨迹中需求分析步骤的 `state` 自然包含 `DELEGATED_TASK_ID`、`ANALYSIS` 与 `ANALYSIS_SUMMARY`，前端 `GraphWorkflowView.vue` 在状态快照面板中展示中文分析摘要与委托状态，渲染失败仍降级为原始文本。
- `WorkflowView` 增加可选只读字段或在 `state` 快照中透出摘要，不改变既有 REST 响应字段名与错误码 `1011`/`1012`；测试 `GraphViewQueryTest.traceDoesNotAdvanceWorkflow` 继续固定只读约束。

## Risks / Trade-offs

- **[委托延迟拖长提交响应]**：多一跳 A2A 与模型推理，原有 `runTimeout=3min` 可能被打满 → 独立配置委托超时与轮询间隔，`GetTask` 轮询有上限，超时即进入可读失败态并保留 `taskId` 供查询；网关 SSE/HTTP 超时口径同步核对。
- **[AgentCard 声明与实现不一致]**：现有 `HTTP+JSON` 声明无 handler → 本期先收敛 AgentCard 声明并加契约测试固定「声明的绑定必须有端点」。
- **[跨进程幂等边界]**：Graph checkpoint 与 runtime `A2aTaskStore` 物理隔离，进程重启可能造成任务标识与快照不同步 → 以确定性 `delegatedTaskId` 派生自 `workflowId`，恢复时先 `GetTask` 核对再决定是否委托，重复委托只命中已完成结果。
- **[授权旁路风险]**：Graph 委托若透传过宽 `X-Allowed-Tools` 可能让 AgentScope 执行写操作 → 委托上下文固定清空写授权，被调侧重新校验；契约测试固定「委托请求无法触发写工具」。
- **[分析产物不可信/空话]**：模型输出不符合结构化契约或空摘要 → 校验必填字段与文本长度，不合规按失败态处理，绝不用自由文本猜测填充 `ANALYSIS`。
- **[双框架替换成本]**：委托逻辑收敛在 `A2aRequirementAnalysisDelegator` 与 `A2aClient` 适配层，runtime 侧收敛在 `A2aRuntimeEndpoint`，后续换用官方 A2A SDK 不改 Graph 节点与前端。

## Migration Plan

1. **阶段 0｜协议对齐**：收敛双侧 AgentCard 传输声明；补充 `requirement_analysis` 技能与结构化产物契约；加 AgentCard/端点一致性契约测试。
2. **阶段 1｜runtime 委托入口**：`A2aRuntimeEndpoint` 支持分析委托参数与结构化产物返回，保持 `/api/v1/chat`、AG-UI 与既有 A2A 调用方行为不变；补单测。
3. **阶段 2｜graph 委托落地**：装配 graph 侧 `A2aClient`；新增 `RequirementAnalysisDelegator` 与 A2A 适配器、`DELEGATED_TASK_ID`/`ANALYSIS_SUMMARY` 状态键、`NODE_ANALYZE` 能力许可；`analyze` 节点改为委托优先并保留本地只读补充；补失败/超时/幂等单测。
4. **阶段 3｜视图与联调**：`GraphWorkflowView.vue` 展示分析摘要与委托状态；经网关跑通「提交→委托分析→中断→批准落库」与「对端停止→可读失败→恢复」两条端到端路径；全量 `mvn test` 与 `openspec validate --strict`。
5. **回滚**：`agent.a2a.delegate-enabled=false`（或回退 `analyze` 节点到本地只读实现）即可让审批流程脱离 AgentScope 独立运行；`scripts/demo-up.ps1 -Embedded` 与既有五进程拓扑均不受影响。

## Open Questions

无（若实施中发现 runtime 分析轮次需超过 `AgentRequest.DEFAULT_MAX_ROUNDS`，可在委托参数中按配置覆盖，不改变规格与任务拆分）。
