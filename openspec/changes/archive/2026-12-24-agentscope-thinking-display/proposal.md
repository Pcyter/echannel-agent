# Proposal: 流式展示 AgentScope 思考过程并在完成后收起

## Why

当前 `POST /api/v1/chat` 是整轮阻塞请求：AgentScope `ReActAgent` 在后端执行「理解—规划—调用工具—观察结果—整理答复」时，前端只显示一句静态「正在理解并处理…」，用户等待 20~70 秒（思维链通道更长）看不到任何进展；等响应返回后，结果正文与 `steps` 一起永久平铺在气泡下方。用户需要的是**思考过程中能看到进展、思考完成后过程自动收起、最终结果清晰留在对话区**。AgentScope 2.0.5 已提供 `ReActAgent.streamEvents(...)` 事件流，具备在不改模型通道协议的前提下把过程实时推给前端的条件。

## What Changes

- **新增流式对话接口**：新增 `POST /api/v1/chat/stream`（SSE，`text/event-stream`），按 AgentScope 事件阶段推送 `thinking`（思考进展）与 `result`（最终结果）事件；保留 `POST /api/v1/chat` 原样可用，旧客户端、冒烟脚本与契约测试不受影响。
- **运行时事件化**：`AgentScopeDialogueRuntime` 由 `agent.call(...)` 切换为消费 `agent.streamEvents(...)`，把 AgentScope 的 `AgentStart` / `ModelCall` / `ToolCall` / `ToolResult` / `AgentEnd` 等事件映射为面向用户的中文阶段摘要（理解 / 梳理步骤 / 执行动作 / 查看结果 / 整理答复），并记录每步耗时；继续复用既有 `ToolRunRecorder`、授权校验、守门网关与 `UserFacingText` 文案分流。
- **前端「思考过程」折叠区**：`ChatPanel` 在发送后展开一个「思考过程」面板，随 SSE 事件逐条追加阶段、摘要与耗时；收到 `result` 后**自动收起**该面板，最终 `text` 与置信度、证据、澄清、降级提示等作为主气泡展示；已收起的面板支持手动展开回看，且历史会话回填时默认收起。
- **展示边界（与现行文案规格一致）**：只推送面向用户的阶段摘要，不推送原始思维链、系统提示词、原始工具入参敏感值、内部工具标识或异常类名。当前 `AnthropicMessagesGateway` 仅解析 `text` 块、丢弃 `thinking` 块，`AgentScopeModelAdapter.doStream` 一次返回单条响应，因此本变更提供的是**事件级思考过程**，不是 token 级原始思维链回放；若后续要展示原始思维文本，需另行放宽 `qa-conversation-copy` 与 `spec.md §7.3` 的展示边界并配套脱敏，不在本次范围内。
- **流式失败可降级**：网关或 SSE 连接中断、超时时，前端回退调用原有 `POST /api/v1/chat`，保证已有「可读错误 + traceId」与结果展示不退化；服务端流式链路的守门、审计与会话/历史写入点与同步链路完全同源。

## Capabilities

### New Capabilities

- `chat-thinking-progress`: 对话进行中向用户实时呈现 AgentScope 的思考阶段与动作摘要、完成后收起过程并展示最终结果的端到端能力（含流式事件契约与前端折叠交互）。

### Modified Capabilities

- `chat-response-traceability`: `steps` 的产出时机从「整轮结束后一次性返回」扩展为「可通过流式事件逐条呈现，且最终 `steps` 仍随结果完整返回」，步骤摘要的中文口径、长度上限与保密边界不变。

## Impact

- **后端**：`echannel-agent-app`（`AgentScopeDialogueRuntime`、`ChatController` 或新增 `ChatStreamController`、`AgentScopeModelAdapter` 若需事件细化）、`echannel-agent-core`（视需要扩展 `AgentRuntime` 流式端口）、既有单测与契约测试补流式用例。
- **网关**：`echannel-agent-gateway` 需确认 Spring Cloud Gateway 对 `/api/agent/**` SSE（长连接、`text/event-stream`、无缓冲）透传及限流口径不变；网关路由与 StripPrefix 不变。
- **前端**：`echannel-agent-web`（`api/client.ts` 新增 SSE 调用与回退、`types.ts` 新增事件类型、`ChatPanel.vue` 新增「思考过程」折叠区与加载态替换）。
- **接口**：`POST /api/v1/chat` 契约零变更；新增 `POST /api/v1/chat/stream`，以 SSE `event:` / `data:` 帧承载，鉴权与 `X-Trace-Id`/`X-Task-Id`/`X-User-Id` 透传口径同 `/chat`。
- **规格关系**：`qa-conversation-copy`、`agent-dialogue-memory-reasoning` 的需求不变；`spec.md` §7.3 展示边界与 §8.3 步骤时间线口径作为本变更的设计约束，不修改产品需求文档。
