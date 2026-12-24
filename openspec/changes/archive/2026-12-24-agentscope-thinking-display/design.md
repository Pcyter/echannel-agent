# Design

## Context

当前链路为整轮阻塞：`ChatController.chat()` → `AgentScopeDialogueRuntime.invoke()` → `ReActAgent.call(...).block(timeout)` → `AgentReply` → 会话与 `AssistantSnapshot` 落库 → `ApiResponse.ok(ChatResponse)`。前端 `ChatPanel.vue` 等待期间只显示「正在理解并处理…」，响应到达后把 `steps` 以 `<ol>` 永久平铺在气泡下方。

已核实的现实约束：

- `io.agentscope:agentscope-core:2.0.5` 提供 `ReActAgent.streamEvents(List<Msg>, RuntimeContext)`，返回 `Flux<AgentEvent>`；事件包含 `AgentStartEvent`、`ModelCallStartEvent/EndEvent`、`ThinkingBlock*Event`、`ToolCallStartEvent/DeltaEvent`、`ToolResultStartEvent/EndEvent`、`AgentEndEvent`、`AgentResultEvent`、`ExceedMaxItersEvent`、`AllToolsDeniedEvent` 等。`StreamOptions` 仅存在于旧 `stream(...)` API，2.0.5 的 `streamEvents(...)` 各重载均不接受该参数，因此增量推理块过滤改由消费侧事件白名单实现。
- `AgentScopeModelAdapter.doStream()` 一次返回单条 `ChatResponse`；`AnthropicMessagesGateway.extractContent()` 只取 `type=text` 的块、丢弃 `thinking` 块。因此**当前后端没有 token 级原始思维链可推**，可实时呈现的是 AgentScope 的阶段/工具事件流。
- `qa-conversation-copy` 与 `spec.md §7.3 展示边界` 明确禁止向用户展示原始思维链、系统提示词与敏感入参原文；`chat-response-traceability` 要求 `steps` 不超过 20 汉字、不含内部标识、最多 5 条。
- 网关 `echannel-agent-gateway` 为 Spring Cloud Gateway WebMVC，`/api/agent/**` 走 `StripPrefix=2` + `/api/agent/**` 令牌桶限流（10 / 5 rps）；前端 `api/http.ts` 统一注入 `X-Trace-Id`/`X-User-Id` 与超时，经 `gatewayUrl()` 单一出口。

## Goals / Non-Goals

**Goals:**

- 思考进行中实时展示面向用户的阶段进展（含顺序与耗时），完成后自动收起、最终结果常驻展示。
- 流式与同步通路共享守门、授权、会话恢复、槽位合并、历史写入与文案分流，不出现两套业务行为。
- `/api/v1/chat` 对外契约零变更；流式失败可恢复且不产生重复写入。

**Non-Goals:**

- 不展示原始思维链文本、系统提示词、模型原始 JSON 或工具入参原文；不改动 `qa-conversation-copy` 规格。
- 不改模型通道协议、不引入 token 级流式模型调用、不新增 Maven/前端依赖。
- 不改网关路由、限流参数、数据库表结构与鉴权模型（仍然仅内网演示、无认证）。

## Decisions

### D1：新增 SSE 接口，与同步接口共享一轮对话编排

新增 `POST /api/v1/chat/stream`，返回 `text/event-stream`；`POST /api/v1/chat` 原样保留。把 `ChatController.chat()` 中「恢复会话 → 构造 `ToolContext`/`DialogueExchange`/`AgentRequest` → 调用运行时 → 保存会话与历史 → 组装 `ChatResponse`」抽成共享编排组件，两入口只差「阻塞取 `AgentReply`」与「订阅事件流并分段输出」。

- 理由：冒烟脚本、契约测试、旧客户端与 `X-Task-Id` 语义零改动；共享编排避免守门/授权/历史写入漂移。
- 备选：把 `/chat` 直接改成 SSE（破坏现有契约，否决）；轮询进度表（增加状态存储与额外请求，且延迟取决于轮询间隔，否决）。

### D2：消费 `ReActAgent.streamEvents`，映射为稳定阶段事件

`AgentScopeDialogueRuntime` 增加流式入口，订阅 `agent.streamEvents(messages, RuntimeContext.empty())`，`ThinkingRecorder` 只处理白名单中的阶段事件（不消费任何 `*DeltaEvent`、原始思维链块或工具入参），按 `AgentEvent` 类别映射为有序阶段：

| AgentScope 事件 | 用户可见阶段 | 摘要来源 |
| --- | --- | --- |
| `AgentStartEvent` / `ModelCallStartEvent` | `UNDERSTAND` | 「正在理解你的需求」 |
| 连续推理/规划事件 | `PLAN` | 「正在梳理处理步骤」 |
| `ToolCallStartEvent` | `ACT` | `UserFacingText.actionName(tool)`，如「查询需求」 |
| `ToolResultStartEvent` / `ToolResultEndEvent` | `OBSERVE` | 「已获取结果，正在整理」 |
| `AgentEndEvent` / `AgentResultEvent` | `ANSWER` | 「整理完成」 |

阶段摘要复用运行时现有 `steps(...)` 收敛逻辑（最多 5 条、每条 ≤20 汉字、只含中文动作名），流式推送的摘要序列与最终 `AgentReply.steps()` 同源，直接满足 `chat-response-traceability` 的一致性要求。`ToolRunRecorder` 继续在 `AuthorizingAgentTool` 内记录成功/失败/拒绝，最终 `AgentReply` 的四条文案出口（自然回答 / 澄清 / 需授权 / 降级）与 `DialogueSlots` 合并逻辑完全不变。

SSE 帧协议：

- `event: thinking` / `data: {"seq":1,"phase":"UNDERSTAND","summary":"正在理解你的需求","elapsedMs":0}`
- `event: result` / `data: <ChatResponse JSON，与 /chat 的 data 同构>`
- `event: error` / `data: {"message":"...","traceId":"..."}`（仅传输/未预期异常；业务降级仍走 `result` 的 `degraded=true`）

`SseEmitter` 超时设为 `agent.dialogue.timeout-seconds + 30s`，订阅链加 `.timeout(timeout)`；每 15 秒发一次 SSE 注释心跳防代理断连，`onCompletion/onError/onTimeout` 统一清理订阅与 emitter。

### D3：前端统一折叠区与流式回退

- `api/http.ts` 增加 `httpStream()`：复用 `gatewayUrl()`、`X-Trace-Id`/`X-User-Id` 注入与 `AbortController` 超时，使用 `fetch` + `ReadableStream`/`TextDecoder` 解析 SSE 帧；`api/client.ts` 暴露 `chatStream(sessionId, input, allowedTools, handlers, signal)`。
- `ChatPanel.vue` 为每个助手 `Item` 增加 `thinking: ThinkingStep[]` 与 `thinkingOpen: boolean`：发出请求后创建占位助手消息并展开「思考过程」，收到 `thinking` 逐条追加，收到 `result` 写入最终 `text`/`meta` 并**立即自动收起**；已收起面板可点击展开回看；历史回填的 `fromHistory` 消息默认收起。原 `<ol class="steps">` 并入折叠区，避免过程重复展示。
- 加载文案从静态「正在理解并处理…」改为随最新 `thinking` 摘要动态更新。

### D4：回退与防重复写入

仅在**未收到任何 `thinking` 事件且连接建立/读取失败**时自动回退调用 `POST /api/v1/chat`（此时服务端尚未产生工具调用）。若已收到阶段事件后连接中断，客户端展示可读错误与 `traceId` 并让用户手动重试，不自动重放可能已执行的写操作；同时服务端在共享编排层以 `(userId, sessionId, taskId)` 记录本轮已落库结果的幂等键，前端重试沿用同一 `X-Task-Id` 时返回已保存的 `AssistantSnapshot`，不再二次执行工具。

- 理由：满足「回退不丢失结果、不出现两条重复助手回复、同一轮不产生两次写入」；避免无状态重试把 `create/approve` 执行两遍。
- 备选：完全不回退（流式不可用时体验退化，否决）；无条件自动重试（写操作重复风险，否决）。

### D5：网关与部署口径

Spring Cloud Gateway WebMVC 对 `text/event-stream` 按流透传，`/api/agent/**` 限流按一次 POST 计一次，不额外占令牌；响应加 `Cache-Control: no-cache`、`X-Accel-Buffering: no`。生产 nginx 反代 `/api` 需关闭该路径的 `proxy_buffering`。回滚只需前端切回 `api.chat()`，后端 `/chat` 始终可用。

## Risks / Trade-offs

- **[事件语义与 `call()` 不等价]** `streamEvents` 的终态消息获取、异常包装与 `ReActAgent` 取消语义需实测核对 → 以契约测试对比 `/chat/stream` 与 `/chat` 在普通问答、工具执行、澄清、未授权、降级五类场景的结果一致性；保留既有 35 类单测全绿。
- **[SSE 长连接被缓冲或超时]** 思维链通道单轮可达 20~70 秒、整轮上限 180 秒，代理缓冲会让「实时」变成「最后一起出现」 → 心跳 + `X-Accel-Buffering: no` + 经网关 `curl -N` 实测分段到达；`demo-up` 起三进程后验证。
- **[事件总量与文案泄密]** 高频 `Delta` 事件可能刷屏或带入原始推理/入参 → `ThinkingRecorder` 事件白名单直接忽略 `*DeltaEvent` 与工具入参，前端按阶段去重追加、只接受 `thinking` 白名单字段，并对摘要做与 `steps` 相同的长度与术语收敛。
- **[幂等键的生命周期]** `(userId, sessionId, taskId)` 幂等键若长期留存会占内存 → 幂等记录跟随 `SessionStore` TTL（默认会话 120 分钟）或由图缓存/set 承载，只保存最终结果引用，不新增表结构。

## Migration Plan

1. 后端先合入共享编排与 `/chat/stream`，`/chat` 行为不变；跑全量单测、`e2e-smoke` 与新增流式契约测试。
2. 网关验证 SSE 透传与限流计数不变。
3. 前端切换 `ChatPanel` 默认走流式，保留 `chat()` 作为回退；按 `manual-checklist.md` 补流式展示与自动收起的手工路径。
4. 回滚：前端开关切回同步 `/chat` 即可，无需后端回滚或数据迁移。
