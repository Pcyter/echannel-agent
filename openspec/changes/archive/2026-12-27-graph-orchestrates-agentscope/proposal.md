# Proposal: 编排式协同——由 Graph 经 A2A 委托 AgentScope 完成需求分析

## Why

当前 `echannel-agent-graph`（:8085）与 `echannel-agent-runtime`（:8082）是两个并列的 A2A 服务端，Graph 的 `analyze` 节点只做本地关键词式历史查询（`LocalRequirementWorkflowTools.findSimilarRequirements` 返回空列表），`openspec/specs/a2a-agent-interop/spec.md` 中「工作流服务发现问答服务」「需求分析节点向独立运行时服务发送任务消息」的场景并未落地，模型的多轮推理能力没有进入确定性审批流程。按「Graph 编排、AgentScope 执行」的单一主导关系打通后，流程状态、人工中断与业务写入仍唯一归属 Graph，认知分析作为可替换的远端能力接入，同时兑现已有 A2A 互联规格。

## What Changes

- **Graph 侧新增 A2A 委托分析能力**：`analyze` 节点（或独立 `agent_analyze` 节点）先按 AgentCard 发现 `echannel-agent-runtime` 的 `dialogue_qa` 技能，再以 `SendMessage` 委托需求分析，按返回的任务标识用 `GetTask` 轮询完成态，产出结构化分析结论写入 `OverAllState.ANALYSIS`，供 `approval_opinion` 生成待人工确认意见。
- **委托任务与流程实例关联**：`workflowId` 派生确定性 A2A `taskId/contextId`，与远端任务标识一起记入流程快照；重试与中断恢复命中远端任务幂等，不重复调用模型或重复写入。
- **授权与中断单一归属**：委托调用不带写工具授权（`X-Allowed-Tools` 置空/仅只读），AgentScope 侧继续走 `GuardedModelGateway` 与 `AuthorizingAgentTool` 默认拒绝；所有业务写入与 HITL 仍只在 Graph 的 `interruptBefore` + `persist` / `review_persist` 完成，避免双中断状态漂移。
- **诚实降级**：对端不可达、AgentCard 不匹配、超时或产物不可解析时，Graph 保留当前 checkpoint 与任务标识并给出可读中文失败提示，不伪造分析结论、不推进到审批意见阶段。
- **AgentCard 与实际传输对齐**：两侧 AgentCard 声明的传输绑定必须与已实现的端点一致（当前声明了 `HTTP+JSON` `/a2a/v1/message:send` 但无对应 handler），发现逻辑按实际可用绑定选择调用。
- **流程视图展示委托结果**：在只读轨迹中呈现委托任务状态与分析摘要，仍不提供任何推进流程的入口。
- 非 **BREAKING**：不改变 `/api/v1/chat`、`/api/v1/workflows/requirements/**`、RDMP REST 契约与现有检查点格式；`agent.runtime.mode=embedded|a2a` 回滚开关保持不变。

## Capabilities

### New Capabilities

无（复用既有能力边界，避免重复拆分）。

### Modified Capabilities

- `a2a-agent-interop`: 落地工作流服务按 AgentCard 发现并委托问答服务的完整契约，明确结构化分析产物、长耗时任务轮询、`workflowId` 与任务标识关联、委托调用只读/不绕过写授权，以及 AgentCard 声明绑定须与已实现端点一致。
- `graph-requirement-workflow`: 需求分析阶段从本地只读查询升级为可经 A2A 委托 AgentScope 取得结构化分析产物；明确委托失败时的流程状态保持与诚实降级口径，以及委托结果纳入检查点快照与幂等键。
- `graph-workflow-viewer`: 执行轨迹按事实呈现需求分析节点的远端委托状态与分析摘要，保持只读约束不变。

## Impact

- **模块**：`echannel-agent-graph` 新增 A2A 客户端装配、委托分析节点/工具适配与失败态处理；`echannel-agent-runtime` 补充结构化分析任务入口与 AgentCard 传输声明修正；`echannel-agent-core` 按需扩展 `A2aProtocol` 产物契约（保持 A2A 1.0 兼容）。
- **配置**：Graph 新增 `agent.a2a.runtime-url`（默认 `http://localhost:8082`）与委托超时参数；沿用网关四条路由与共用令牌桶，不新增端口。
- **依赖**：仅复用既有 `A2aClient` / `HttpJsonRpcA2aClient`，不引入新第三方 SDK；不修改 RDMP 业务表与 MCP 工具面授权规则。
- **前端**：`GraphWorkflowView.vue` / `api/graph.ts` 仅展示轨迹中新增的委托摘要字段，不改对话链路与 `VITE_AGUI_ENABLED` 开关。
