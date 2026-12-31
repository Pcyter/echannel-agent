# Design

## Context

动机与范围见 `proposal.md`，行为契约见三份规格增量（`chat-turn-interjection`、`chat-turn-interruption`、`chat-thinking-progress`）。当前实现约束：

- 流式入口为 `POST /api/v1/chat/stream`（`ChatStreamController` → `ChatTurnOrchestrator#prepare/streamReply/finish` → `AgentRuntime#invokeStream`），`SseEmitter` 已设置 15s 心跳与 `onCompletion/onError/onTimeout`，但回调只取消心跳，不联动运行时；`executor.execute` 中的调用链不感知客户端断连。
- 前端 `ChatPanel.vue` 在 `loading` 时禁用发送，`activeStream.abort()` 仅在组件卸载时调用，服务端无取消入口。
- 运行时 `AgentScopeDialogueRuntime#invokeStream` 通过 `agent.streamEvents(inputMessages, runtimeContext).timeout(...).doOnNext(...).blockLast(...)` 阻塞消费 `Flux<AgentEvent>`；`AgentRuntime` 端口只有 `invoke` / `invokeStream` 两个方法。
- AgentScope 2.0.5 原生提供 `io.agentscope.core.agent.Agent#interrupt(Msg)`、`io.agentscope.core.interruption.InterruptControl`（`trigger(source, userMsg)`）、`InterruptSource.USER` 与 `AgentEventType.REQUEST_STOP`，以及 `RuntimeContext` 键值扩展；这是协作式中断与「带用户消息中断」的原生基础。
- 现有幂等：`X-Task-Id` + `userId|sessionId|taskId` 已完成缓存；降级轮不入缓存；同任务号并发用 `idemLocks` 串行化。
- 在途变更 `frontend-chat-streaming-markdown` 计划新增 `text-delta` 增量帧；本变更不改动其定义，只新增独立的 `interjection-*` 与 `cancelled` 事件，并约定一轮唯一终态。

## Goals / Non-Goals

**Goals:**
- 不终止当前轮的情况下把插话合并进模型上下文，且客户端能看到接收/并入/未并入三种状态。
- 支持显式停止、断连联动停止，并能用新任务标识按新输入重开。
- 取消与结果竞争时只有一个终态，已执行写操作不回滚、重开不重复写入。
- 保持同步 `/chat`、旧 SSE 客户端、`result`/`error` 语义与 a2a/harness/legacy 两种运行模式可回退。

**Non-Goals:**
- 不做活动轮/插话队列的服务端持久化与跨实例共享（内存态，单实例 app；重启即失效，沿用现有手动重试口径）。
- 不做排队式消息（等本轮结束后自动依次发送），不做写操作补偿事务。
- 不定义 AG-UI 新事件类型；AG-UI 链路保持既有 `RUN_FINISHED.outcome.interrupts[]` 人工确认语义，取消仅在其自有恢复模型内对齐。
- 不改造同步 `/api/v1/chat` 的请求/响应结构。

## Decisions

### D1. 活动轮注册表与协作式取消（app 编排层）

新增 `ActiveTurnRegistry`（`ChatTurnOrchestrator` 内部或独立组件），键为 `userId|sessionId|taskId`，值为 `ActiveTurn`：

- 字段：`AtomicBoolean terminal`、`Queue<Interjection>`（有界，默认容量 8）、`Consumer<SseFrame> sink`（仅 SSE 轮次有，同步链路传入空实现）、`TurnControl runtimeControl`、`AtomicBoolean writeOccurred`（由 `ToolRunRecorder` 或写工具结果回填）。
- 生命周期：`ChatStreamController#stream` 在启动执行器前登记，`onCompletion/onError/onTimeout`、发送心跳失败、`cancelled` 终态或 `finish` 结束时注销（`remove(key, activeTurn)` 幂等）。
- 显式取消：新增 `POST /api/v1/chat/turns/cancel`，请求体 `{sessionId, taskId}`，身份取 `X-User-Id`；命中且未终态 → 置取消标志、触发 `runtimeControl.cancel()`、CAS 抢占终态，由 SSE 线程发送 `cancelled`；未命中/已终态 → 返回 `code=0, data={cancelled:false, reason:"NO_ACTIVE_TURN"}`，不报 500。
- 断连：`SseEmitter` 回调与心跳写失败均调用同一 `cancel(reason=CLIENT_DISCONNECTED)` 路径，保证「客户端已走、后端不空跑」。

**备选**：把取消做成 `Thread.interrupt` 硬中断（虚拟线程 + `blockLast` 会抛 `InterruptedException` 包装）——会破坏 Reactor 超时/资源回收语义，且工具执行中断点不可控，弃用；采用 Reactor `Disposable.dispose()` + AgentScope 原生 `interrupt()` 的协作式路径。

### D2. AgentRuntime 端口的控制抽象

新增值对象 `TurnControl`（`interrupt(String supplement)`、`cancel()`、`cancelled()`、`writeOccurred()`）与监听回调 `Consumer<InterjectionSignal>`（accepted/applied/rejected 或等价枚举）。`AgentRuntime` 增加默认方法重载：

```java
default AgentReply invokeStream(AgentRequest request, ToolContext context,
        Consumer<ThinkingEvent> progress, TurnControl control,
        Consumer<InterjectionUpdate> interjectionSink) { ... }
```

默认实现回退到旧 `invokeStream` 并忽略控制，保证未改造实现（以及 a2a 适配的降级路径）行为不变；`AgentScopeDialogueRuntime` 覆写该重载。`ChatStreamController` 优先走新重载，同步 `/chat` 继续走 `invoke`。

### D3. 运行时取消：订阅释放 + 框架原生中断

`AgentScopeDialogueRuntime` 不再直接 `blockLast` 的匿名链，改为持有 `Disposable`：

- `TurnControl.cancel()` 设置原子标志并 `subscription.dispose()`；同时通过适配器调用底层 `Agent#interrupt()`（`InterruptSource.SYSTEM` 或空消息）让正在进行的模型/工具调用尽快收敛，而不是等完整超时。
- `doOnNext` 在分发 `ThinkingRecorder` 前检查取消标志，已取消则丢弃后续事件；`catch` 中识别取消（`AtomicBoolean` 优先于异常类型）→ 返回带 `TurnStatus`「已停止/已取消」标记的取消结果对象，不构造「模型通道异常」降级文案。
- 整体 `timeout(turnTimeout)` 保留；取消只释放本轮订阅与 agent 资源，不触碰会话存储里已写入的消息（取消轮不写 `assistant` 消息，也不写入幂等缓存）。
- `AgentScopeDialogueRuntime` 内所有在途写工具仍是 `RdmpClient`，取消只阻断后续工具调用，不撤销已完成的调用，与规格「写操作不回滚」一致。

### D4. 插话合并：原生 `interrupt(Msg)` + 检查点排空

- 适配器的 `Agent`（HarnessAgent/legacy ReActAgent 均实现 `Agent`）在运行时内构建，保留引用到本轮 `TurnControl`。`TurnControl.interrupt(text)` 把文本包装为 `Msg(user)` 并调用 `agent.interrupt(userMsg)`；AgentScope 的 `InterruptSource.USER` 语义会把该消息作为后续用户输入处理，而不是作为异常终止。
- 双保险的检查点排空：运行时消费 `streamEvents` 时，在 `REQUEST_STOP`/`AGENT_END` 或模型调用结束事件处，若插话队列非空，则由运行时循环重新以「已累积上下文 + 待处理用户消息」再次进入 `agent.streamEvents(...)`（同一 `RuntimeContext` / `AgentState`），直到队列为空或到达终态。这样无论框架版本把中断表现为「流内继续」还是「本轮流终止后重入」，客户端都只看到同一轮持续输出。
- 合并时机只在模型调用/工具调用的安全边界，绝不向进行中的 HTTP 模型请求追加片段。
- 每条插话入队前做：体积上限（复用守门 `max-payload-bytes`）、L2 拦截与脱敏（与用户输入同一分类/守门组件）；被拒则立即回 `interjection-accepted?` 的拒绝响应（HTTP 层返回可读原因，不进入队列、不影响主轮）。
- 无待合并检查点（本轮已收口或已生成最终答复）时，未处理的插话在终态帧/响应中标 `UNMERGED`，前端展示「未并入」并提供作为下一轮发送。

**探针结论（`AgentInterruptProbeTest`）**：AgentScope 2.0.5 的 `Agent#interrupt()`/`interrupt(Msg)` 只是框架协作式中断信号，不能打断阻塞中的底层模型 HTTP 调用，且 `interrupt(Msg)` 的补充消息不会进入当次模型入参，调用过 `interrupt()` 的 agent 实例还会进入取消态影响复用。因此插话不中断正在运行的模型/工具步骤（与规格「不得强行改写单次模型请求输入」一致）：运行时在模型步骤结束后的安全检查点排空队列，把脱敏后的补充作为追加 USER 消息并入上下文，同一 agent 上按「首次调用 = 本轮输入 + 已并入补充；重入 = 仅追加新补充」重入 `streamEvents`，直到无待合并插话或达到迭代上限；取消仍以 `dispose` 订阅 + 唤醒等待线程 + 原生 `interrupt()` 收敛。

**备选**：不改模型上下文，把插话当作下一轮消息排队——不符合用户确认的「合并提交给运行中的大模型」语义，弃用。

### D5. 帧与端点契约

- 新增 HTTP 接口：
  - `POST /api/v1/chat/turns/interject`（app，走网关 `/api/agent/...`）：`{sessionId, taskId, input}` → `{accepted, seq, status: QUEUED|REJECTED, message?}`；无活动轮返回 `code=0, data={accepted:false, status:"NO_ACTIVE_TURN"}`。
  - `POST /api/v1/chat/turns/cancel`：`{sessionId, taskId}` → `{cancelled, reason}`。
  - 两者均按 `X-User-Id` 隔离；`X-Trace-Id` 沿用过滤器生成的追踪号写入响应与日志。
- 新增 SSE 事件（沿用 `SseEmitter.event().name(...)`，与 `thinking/result/error` 同通道）：
  - `interjection-accepted`：`{seq, input主要摘要/原文脱敏后文本, at}`
  - `interjection-applied`：`{seq, checkpoint:"MODEL_CALL_BOUNDARY|TOOL_RESULT_BOUNDARY"}`
  - `cancelled`：`{reason:"USER_STOPPED|CLIENT_DISCONNECTED|TIMEOUT", traceId, partialText?, steps?, writeOccurred}`
  - 由活动轮串行发送（synchronized on emitter 或在单线程 `Sinks.Many` 上汇聚），避免插话线程、取消线程与主执行线程并发写 SSE 造成帧交错。
- 终态唯一：`ActiveTurn#claimTerminal(TERMINAL_RESULT|TERMINAL_ERROR|TERMINAL_CANCELLED)` 用 CAS；发送责任归抢占成功者。已进入 `result` 后到达的取消按「任务已结束」幂等返回。
- `ChatStreamEvent` 前端联合类型新增三帧；`http.ts` 分发未知事件保持兼容，`client.ts` 透传新事件名。如果 `frontend-chat-streaming-markdown` 同期落地，`text-delta` 与本变更事件并列，不互相覆盖。

### D6. 前端交互与状态机

`ChatPanel.vue` 状态位扩展：`activeTurn: {taskId, traceId, input, controller} | null`，`items` 增加插话条目（`role:'user', kind:'interjection', interjectionSeq?, mergeState:'PENDING'|'APPLIED'|'UNMERGED'`）。

- 输入框在生成期间不再禁用，提供四个独立操作：
  - 「停止」→ 清空尚未发送的追加任务队列并调 `api.cancelTurn(sessionId, activeTaskId)`，等待当前 SSE 收口；输入为空仅停止。
  - 「停止并重发」→ 先清空追加队列并 `cancelTurn`，待旧流收口（或超时 abort）后以新 `taskId` 用输入框内容调用 `runTurn` 重开。
  - 「插话」按钮 → 调 `api.interject(sessionId, activeTaskId, text)`，成功后追加插话气泡为「待并入」，收到 `interjection-applied` 置「已并入」；收到终态时仍为 PENDING 的置「未并入」。
  - 「追加任务」→ 输入插入当前对话流并进入本地追加队列（显示「追加任务 · 本轮结束后自动发送」），不打断当前轮；当前轮收到 `result` / `error` / `cancelled` 终态后，自动以新 `taskId` 在同一会话发起下一轮，多条按提交顺序依次执行；Enter 提交（生成期间等同追加任务），Shift+Enter 换行。
  - 点「停止并重发」→ 先 `cancelTurn`，待旧流 `cancelled`（或超时降级：前端 abort 旧流）后，以新 `taskId` 调用既有 `runTurn`，输入框内容作为新轮；不等待旧轮若服务端已在终态也允许直接重开。
- 收到 `cancelled`：保留 `item.text` 与 `item.thinking`，设 `item.cancelled = true`，显示「已停止」与「重新发送」（原输入新 `taskId`）以及「编辑后重发」（回填输入框）；不再走现有的断流错误分支与自动回退 `/chat`（`cancelled` 是正常终态，不触发 fallback）。
- `runTurn` 现有「零 thinking 帧失败自动回退同步 `/chat`」保留，但取消/插话触发的异常在取得 `cancelled` 或显式停止后跳过 fallback，避免停止后被同步接口重新执行。
- AG-UI 通道（`VITE_AGUI_ENABLED=true`）首期保持现有 `RUN_FINISHED` 中断语义；若开启该开关，停止按钮仅本地 abort 并给出「当前通道不支持服务端停止/插话」的明确提示，不静默假装成功（design 边界，spec 不强制 AG-UI 新事件）。

### D7. 运行模式与边界

- `agent.runtime.mode=embedded`（默认）：插话与取消全量生效。
- `agent.runtime.mode=a2a`：`A2aAgentRuntime` 通过新增的可选 A2A 控制方法（`interject` / `cancel`，JSON-RPC method 名在实现时按 `A2aProtocol` 既有约定登记，对端未实现时返回 method not found）转发到 `:8082` 运行时的 `A2aRuntimeEndpoint`；运行时端把同一 `TurnControl` 挂到本机活动轮注册表。首期若对端未升级，明确返回「当前运行模式暂不支持补充/停止」的中文降级结果，而不是静默丢弃；取消至少保证客户端 abort 使运行时 HTTP 订阅取消。
- harness 与 legacy 两种 agent 都实现 `Agent#interrupt`，D3/D4 均适用；`legacy` 模式继续作为回滚开关。
- 历史与持久化：取消轮不写入 `ConversationHistoryStore` 的 assistant 轮（未完成不污染历史），不写 `SessionStore` 的 assistant 消息；插话文本按既有脱敏规则在会话/日志落盘时处理，避免插话原文绕过脱敏。

### D8. 配置

新增（均带默认值，不改既有键）：`agent.dialogue.interjection-enabled`（默认 `true`，关闭后退化为「停止并重发」与「下一条消息」）、`agent.dialogue.interjection-queue-capacity`（默认 `8`，超出返回可读「插话过多」）。无新增依赖、无数据库/Redis 变更。

## Risks / Trade-offs

- [AgentScope `interrupt(Msg)` 在 HarnessAgent 与 ReActAgent 上的续跑表现可能不同（流内继续 vs 需重入）] → D4 用「原生 interrupt + 检查点重入循环」双路径统一；实现第一步先写一个最小验证测试锁定两个实现的真实行为，再落控制层。
- [SSE 并发写帧交错/已关闭 emitter 写失败] → 所有帧经活动轮单线程转发器汇聚；发送失败转走取消与注销，不向客户端抛错。
- [取消与模型产出结果竞争导致双终态] → CAS `claimTerminal`，发送前检查抢占，未抢占者丢弃；补并发单测。
- [取消时写工具正在执行，已发出的 HTTP 无法撤回] → 文档与 `cancelled.writeOccurred` 如实标记；重开使用新 `taskId`，不依赖旧任务缓存，不与已写入需求冲突；不做补偿（Non-Goal）。
- [a2a 模式未升级对端时插话/取消不可用] → 明确中文降级而非静默丢弃；单实例默认 embedded 为主要验收路径，a2a 控制方法作为独立任务并有降级测试。
- [活动轮内存态在多副本/重启下丢失] → 与现有会话幂等缓存的进程内定位一致；重启后取消返回无活动轮，客户端展示可读提示并允许重新发送；不扩大为分布式状态改造。
- [插话绕过守门成为提示注入通道] → 插话与普通输入走同一守门/脱敏/体积限制并记录 traceId；L2 命中的插话不进入上下文。
- [与在途 `frontend-chat-streaming-markdown` 并发修改 `ChatPanel.vue` 与帧类型] → 复用其 `text-delta` 命名，差异仅在终态事件集合；实现前先确认该变更是否已归档，若已归档则把 `text-delta` 作为既有契约对接，避免重复定义。

## Migration Plan

1. 合入后端活动轮注册表、取消端点与 `TurnControl`（默认关闭插话可通过配置回退），默认值开启插话不影响既有客户端。
2. 前端随后合入状态机与输入区改动；旧客户端未发送新帧解析，未知事件被忽略，`result`/`error` 契约不变。
3. 回滚：`agent.dialogue.interjection-enabled=false` 关闭插话（保留停止/重开）；必要时前端回退发送按钮禁用版本；无数据库/协议破坏性变更。
4. 验收：后端单测 + 契约测试，前端 typecheck/build 与手工「插话合并 / 停止 / 停止并重发 / 关闭面板断连」四条路径；a2a 模式下至少验证未升级对端的中文降级。

## Open Questions

无影响范围与任务拆解的未决问题。历史记录不改模型结构：插话不新增 `ConversationTurn` 字段，已并入的补充仅在当轮助手结果的 `steps` 中体现「已并入用户补充」摘要；刷新后历史回填只展示最终答复与步骤，不回填临时插话气泡（本变更范围内接受，后续如需历史回放插话另立变更）。
