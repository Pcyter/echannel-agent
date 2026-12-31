# Proposal

## Why

当前前端对话虽已引入 `marked + DOMPurify` 并对最终文本做 Markdown 渲染，但后端两条流式链路都没有真正的正文增量：默认启用的 `POST /api/v1/chat/stream` 只推 `thinking`/`result`/`error` 帧，完整回复随 `result` 一次性整段下发；可选的 AG-UI 链路里 `AguiEventMapper.reply()` 也把整段最终文本塞进单个 `TEXT_MESSAGE_CONTENT` 帧。用户在模型生成期间长时间只看到思考摘要或空白，结束时正文一次性冒出，长回复与结构化 Markdown（表格、代码块）的等待感和跳动感明显。

## What Changes

- **正文增量帧（默认 SSE 链路）**：`/api/v1/chat/stream` 在 `thinking` 与最终 `result` 之间新增 `text-delta` 事件帧，承载本轮助手正文的有序文本片段（`{delta, seq?}` 或等价结构）；`result` 仍携带与同步 `/api/v1/chat` 完全一致的完整 `text` 及元信息，作为权威收口，增量帧不替代、不改写 `result` 契约。
- **AG-UI 真增量（:8082 链路）**：运行时在模型正文产出过程中发射多个 `TEXT_MESSAGE_CONTENT` 增量帧（共享同一 `messageId`，以 `TEXT_MESSAGE_START` 开始、`TEXT_MESSAGE_END` 收口），替换当前“最终结果单帧整段”的映射；`RUN_FINISHED.outcome` 与中断/恢复语义不变。
- **模型通道真流式**：`ModelGateway`/`RawModelGateway` 新增流式调用（`streamChat(messages, options, onDelta)`，默认回退为同步 `chat` 单段回调）；`GuardedModelGateway` 在入站守门后委托流式调用并按最终响应审计；`AnthropicMessagesGateway`（含 Newland）以 `stream: true` 读 SSE 增量文本并透传 `onDelta`；`MockRawModelGateway` 以协议 JSON 分片模拟增量；其余通道走默认单段回退。
- **运行时文本增量出口**：`AgentScopeModelAdapter.doStream` 改为后台调用 `streamChat`，增量解析模型协议 JSON 的 `answer` 字段并逐片发出增量 `ChatResponse`（终帧携带 finishReason/usage、不重复文本）；`AgentScopeDialogueRuntime` 从主 Agent 的 `TextBlockDeltaEvent` 提取正文并通过新增的正文增量回调下发（同轮出现工具调用时发重置信号），继续过滤思维链、工具入参与子 Agent 事件，不改变 ReAct、授权、幂等与降级流程。
- **前端逐字追加与流式 Markdown**：`ChatPanel.vue` 消费 `text-delta` 与 AG-UI `TEXT_MESSAGE_CONTENT`，把片段追加到当前助手气泡；渲染管线复用 `marked(gfm, breaks) + DOMPurify`，对“尚未闭合”的代码块、表格、列表、行内标记做容错渲染（不报错、不产生未净化 HTML、不发生布局跳动），并按动画帧/时间窗节流重渲染与自动滚动，避免每个 token 全量 parse 造成卡顿。
- **最终一致性与回退**：收到 `result`（或 AG-UI 终态）后以权威完整文本覆盖增量拼接结果，修正丢帧/重复；保持现有“建连前失败回退同步 `/chat`、中途断流手动重试、同 `taskId` 幂等不重复写入”的语义；历史会话回填仍一次性渲染完整 Markdown，不发起流式请求。
- **不做**：不引入新的 Markdown 引擎或代码高亮库（沿用 `marked`+`dompurify`，不新增 highlight.js/Shiki）；不改变响应信封、业务错误码、数据库/Redis 结构与 `result` 字段；不改造需求/工作流等非对话页面；不强制开启 `VITE_AGUI_ENABLED`（两条链路都具备增量能力，默认开关策略保持现状）。

## Capabilities

### New Capabilities

- `chat-message-markdown-rendering`: 助手正文在流式生成过程中与历史回填时的 Markdown 安全渲染、未闭合语法容错、增量节流与自动滚动、最终文本对账等前端表现约束。

### Modified Capabilities

- `chat-thinking-progress`: 在既有 `thinking`/`result`/`error` 分帧契约中增加正文 `text-delta` 增量帧的顺序、保密与最终结果权威收口要求。
- `agui-runtime-streaming`: 把 `TEXT_MESSAGE_CONTENT` 由终态单帧整段改为生成过程中的多帧增量，并约束同一 `messageId` 的起止与终态对账。

## Impact

- **后端 app**：`ChatStreamController` 增加 `text-delta` 帧发送；`ChatTurnOrchestrator.streamReply`/`AgentRuntime.invokeStream` 增加正文增量回调参数（或等价的监听器对象），同步链路传 `null`/空实现，保持 `ChatController` 行为不变。
- **后端 runtime/core**：`AgentScopeDialogueRuntime` 识别 AgentScope 2.0.5 `TextBlockDeltaEvent`（主 Agent、非子 Agent）并回调；`AgentScopeModelAdapter` 流式解析协议 JSON 的 `answer` 字段发出增量 `ChatResponse`；核心模型层 `ModelGateway`/`RawModelGateway`/`GuardedModelGateway`/`AnthropicMessagesGateway`/`MockRawModelGateway` 增加流式能力（默认单段回退，不破坏既有同步调用与守门入站检查）。`AguiRuntimeEndpoint`/`AguiEventMapper` 支持流式增量帧而非仅 `reply()` 终态映射。
- **前端 web**：`api/client.ts` 的 `ChatStreamEvent` 联合类型新增 `text-delta`；`api/agui.ts` 已具备 delta 字段与事件常量；`ChatPanel.vue` 增加增量追加、节流渲染、终态覆盖与滚动策略；`types.ts` 同步。无新增运行时依赖。
- **测试**：扩展 `ChatStreamControllerTest`、`DialogueReplayContractTest`、`AguiRuntimeEndpointTest` 及前端/契约测试，覆盖增量顺序、`result` 权威覆盖、半段 Markdown、XSS 净化、断流回退与幂等。
- **配置/文档**：可能新增前端节流相关常量（无需后端配置）；更新 `docs/` 中 SSE 帧与 AG-UI 事件说明（如存在）。不涉及端口、部署拓扑、数据库或配置键破坏性变更。
