# Proposal: 双运行时拆分（Spring AI Alibaba Graph + 独立 AgentScope 服务）与 A2A / AG-UI 互联

## Why

当前 `echannel-agent-app` 把「确定性审批流程」与「多轮思考问答」都压在同一个进程、同一个 AgentScope 2.0.5 运行时里：需求审批只能靠对话工具的写授权门控，没有可恢复的流程状态与人工中断点；而长会话、多工具问答与流程编排互相牵制，框架换代需要改整个 app。把两种范式按进程拆开，并用标准协议互联，可让流程用 Graph 的 checkpoint/HITL 承载、问答用 AgentScope 的多轮思考承载，未来任一框架替换的成本收敛在单个进程内。

## What Changes

- **新增 Spring AI Alibaba Graph 工作流服务**：落地一条真实可运行流程「需求提交 → 需求分析 → 审批意见生成 → 落库」，接入现有 `echannel-agent-rdmp` 的需求/审批/历史数据，验证 MCP 工具调用与 HITL 中断/恢复（暂停、编辑/批准、从 checkpoint 续跑）。
- **抽出独立 AgentScope Java 服务**：将 `echannel-agent-app` 中现有的 `AgentScopeDialogueRuntime`（`ReActAgent` + `AgentScopeModelAdapter` + `AuthorizingAgentTool` + `SessionStore`/`DialogueSlots` 记忆）迁至独立进程，承接「多轮思考 + 多工具 + 长会话」问答；`echannel-agent-app` 的 `POST /api/v1/chat` 及流式入口对外契约、会话历史、守门脱敏与写授权语义保持不变。
- **服务间走 A2A 1.0**：Graph 服务与独立 AgentScope 服务通过 AgentCard 发现、`SendMessage`/`GetTask` 互调，含跨网络 HITL 中断与恢复；传输优先 HTTP+JSON / JSON-RPC，gRPC 为可选绑定。
- **前端走 AG-UI**：Vue 前端与独立 AgentScope 服务之间以 AG-UI 事件流（`RUN_*` / `TEXT_MESSAGE_*` / `REASONING_MESSAGE_*` / `TOOL_CALL_*` / `CUSTOM`）消费思考进展、最终结果、中断与恢复；现有「思考过程」折叠区语义沿用。
- **升级依赖基线**：从 Spring Boot 4.0.8 / Spring AI 2.0.x / Spring Cloud 2025.1.3 升级到与 Spring AI Agent 0.8.1 对表的 Boot 4.2.x / Spring AI 2.1.x 线，引入 `spring-ai-alibaba-graph-core` 与 A2A / AG-UI 传输依赖；须先验证内网私服 `echannel_virtual` 可得性与兼容性。
- **收口进行中的 SSE 变更**：`agentscope-thinking-display` 的运行时事件流改造与 AG-UI 事件流存在职责重叠；先完成或迁移该变更，避免两套思考进展协议并存。
- **BREAKING（内部部署）**：运行时由 app 内嵌改为独立进程，三进程演示脚本与网关路由需扩展为四进程；对外部 `/api/v1/chat` 与 RDMP REST 契约无破坏。

## Capabilities

### New Capabilities

- `graph-requirement-workflow`: 基于 Spring AI Alibaba Graph 的需求提交→分析→审批意见生成→落库确定性工作流，含 MCP 工具绑定、checkpoint 持久化与 HITL 中断/恢复
- `a2a-agent-interop`: Graph 服务与独立 AgentScope 服务间基于 A2A 1.0 的 AgentCard 发现、消息/任务调用与跨进程 HITL 中断恢复
- `agui-runtime-streaming`: 前端经 AG-UI 协议消费独立 AgentScope 服务的事件流、思考进展与 HITL 中断/恢复

### Modified Capabilities

- `agent-dialogue-memory-reasoning`: 「多轮记忆由运行时统一承载」与「推理过程由统一运行时承载且不绕过守门」扩展为跨进程边界——记忆由独立 AgentScope 服务承载并与现有 `SessionStore`/Redis 同源，模型守门、工具白名单与写授权在服务间透传且不得放宽

## Impact

- **模块/进程**：新增 `echannel-agent-graph`（Graph 工作流服务）与 `echannel-agent-runtime`（独立 AgentScope 服务）；`echannel-agent-app` 收缩为对话接入与编排入口；`echannel-agent-rdmp` 提供数据/MCP 工具面；`echannel-agent-gateway` 增加 A2A / AG-UI 路由。
- **前端**：`echannel-agent-web` 的 `api/http.ts`、`api/client.ts`、`ChatPanel.vue` 从自定义 SSE 帧切换为 AG-UI 事件帧与 `resume[]` 恢复。
- **依赖**：升级 Spring Boot 4.2.x / Spring AI 2.1.x / Spring Cloud 对应版本；新增 `spring-ai-alibaba-graph-core`、`spring-ai-agent-a2a-server-*`、`spring-ai-agent-a2a-client`、`agentscope` A2A / AG-UI 扩展；须先做依赖可得性与 API spike。
- **数据**：Graph checkpoint 存储（内存/Redis/MySQL 待设计定夺）；复用现有 `SessionStore` / `ConversationHistoryStore` / `ApprovalService`，不改 RDMP 表结构。
- **安全**：A2A / AG-UI 端点默认无认证，须在内网网关层补齐与现有 `X-User-Id`/`X-Trace-Id` 透传一致的边界；守门脱敏与 WRITE 默认拒绝规则不得因跨进程而绕过。
- **规格关系**：`chat-response-traceability`、`qa-conversation-copy`、`chat-conversation-history`、`rdmp-dialogue-tool-calling`、`rdmp-requirement-management` 的对外契约不变；`spec.md` §7 作为多轮记忆问答的产品约束，不修改产品需求文档。
