# Proposal

## Why

当前 AI 对话一旦发起，用户只能等待整轮结束：输入框在 `loading` 期间被禁用，唯一的中断方式是关闭抽屉导致浏览器断开 SSE，而服务端并不感知断连、模型与工具仍会跑完。长耗时（内部模型单轮 21~71 秒）场景下，用户补充条件、纠正方向或放弃错误生成的诉求无法满足，也没有「按刚输入的内容立即重开」的明确入口。

## What Changes

- **插话（运行中补充并合并上下文）**：流式生成期间允许用户在输入框继续输入并发送；插话**不终止**当前模型运行，而是把补充内容登记到该 `(userId, sessionId, taskId)` 活动轮的插话队列，由运行时在 ReAct 循环的安全检查点（下一次模型调用前）把插话作为新增用户消息合并进本轮上下文，模型基于「原始输入 + 已到达插话」继续作答。
- **插话可见反馈**：插话提交后立即在对话区追加一条带「插话」标记的用户气泡，并经 SSE 新增 `interjection-accepted` 帧回显服务端已接收的 `seq` 与内容摘要；合并发生时再推 `interjection-applied` 帧，前端据此把「待并入」状态更新为「已并入」。插话内容同样走出网守门与脱敏，L2 命中时拒绝并入并回可读原因，不影响主轮继续。
- **中断并按新内容重开**：生成期间发送按钮旁提供「停止并重发」动作（输入框有内容时），先请求新增的 `POST /api/v1/chat/turns/cancel`（按 `sessionId` + 当前 `taskId` 协作式取消活动轮），服务端在当前模型调用/工具步骤的安全边界停止运行、不回滚已执行的写操作；随后前端以**新 `taskId`**、同一 `sessionId`、刚输入的内容发起新一轮，复用既有 `X-Task-Id` 幂等与授权勾选。输入框为空时「停止」仅取消当前轮，保留已收到的部分内容并标记为「已停止」，不自动重发。
- **服务端活动轮登记与取消**：`ChatTurnOrchestrator`（及 a2a 模式下的运行时侧）维护 `(userId, sessionId, taskId) -> 活动轮句柄` 注册表，支持协作式取消信号（Reactor `dispose` / 中断标志）与插话队列；SSE 客户端断连 SHALL 联动取消活动轮（与显式取消同一路径），避免「前端已走、后端空跑」。取消按会话与用户隔离，取消他人或不存在的任务返回可读的无活动轮结果而非异常。
- **取消/插话与终态帧契约**：被取消的轮次推送 `cancelled` 终态帧（携带已产生的 `thinking`/`text-delta` 进度摘要、是否已有写操作发生的标志与 `traceId`），不再推 `result`；插话相关帧为独立命名事件，不改变既有 `thinking`/`result`/`error` 字段语义。
- **前端状态机改造**：`ChatPanel.vue` 解除「生成中禁止输入」，区分「发送（插话并入运行中轮 / 空闲时开新轮）」与「停止（仅取消）」「停止并重发（取消 + 新 taskId 重开）」；插话气泡、待并入/已并入标记、停止后保留部分内容与「重新发送」操作均在现有对话流内呈现，不新增第二条助手气泡。
- **与在途变更对齐**：正文增量帧沿用在途变更 `frontend-chat-streaming-markdown` 提出的 `text-delta` 命名与权威 `result` 收口；本变更新增的 `cancelled` 为另一终态，二选一收口（`result` / `error` / `cancelled`）。若该变更先归档，本变更按主规格落字；同期实施时共享同一帧类型联合，不重复定义。
- **不做**：不做「排队等当前回答结束后自动依次发送」的独立队列模式（插话即合并，不等终态）；不做刷新页面/断线后凭 `taskId` 拉回后台仍在运行结果的服务端任务持久化（活动轮注册表为内存态，重启即失效，既有手动重试 + 幂等口径不变）；不回滚已完成的需求写操作、不提供写操作补偿事务；不改同步 `POST /api/v1/chat` 的请求/响应结构；不强制开启 AG-UI 通道，AG-UI 链路的对应能力仅在其既有中断/恢复模型内对齐，不新增 AG-UI 事件类型。

## Capabilities

### New Capabilities

- `chat-turn-interjection`: 活动对话轮运行期间接收用户插话、在安全检查点合并进模型上下文、回执与状态反馈，以及插话内容的守门/脱敏/隔离约束。
- `chat-turn-interruption`: 用户主动停止活动轮、SSE 断连联动取消、停止后以新内容新任务重开，以及取消时的终态、部分结果保留与写操作不回滚口径。

### Modified Capabilities

- `chat-thinking-progress`: SSE 分帧契约在 `thinking`/`result`/`error` 之外增加 `interjection-accepted`、`interjection-applied`、`cancelled` 事件，并明确一轮以 `result`/`error`/`cancelled` 之一收口；取消后不再产生本轮阶段与正文增量事件。

## Impact

- **后端 app**：新增 `ChatTurnControlController`（`POST /api/v1/chat/turns/cancel`，插话复用 `POST /api/v1/chat/stream` 同会话活动轮或新增 `/interject` 端点，design 阶段定夺）；`ChatStreamController` 注册/注销活动轮、`onCompletion/onError/onTimeout` 联动取消、发送新帧；`ChatTurnOrchestrator` 增加活动轮注册表、取消信号与插话队列，并把取消/插话传入运行时端口。
- **后端 core/runtime**：`AgentRuntime` 端口增加带取消/插话上下文的流式重载（或引入 `TurnHandle`/`TurnControl` 参数对象，旧 `invokeStream` 默认方法保留）；`AgentScopeDialogueRuntime` 在 `Flux<AgentEvent>` 订阅上支持 `dispose` 协作取消，并在 ReAct 迭代边界排空插话队列、合并为追加用户消息；a2a 模式下 `A2aAgentRuntime` 需把取消/插话传播到 :8082（若无对应 A2A 方法，先以本进程取消 + 明确「a2a 插话/取消语义受限」降级，design 中给出取舍）。
- **前端 web**：`api/client.ts` 与 `api/http.ts` 增加取消接口与新事件类型；`ChatPanel.vue` 输入区与发送/停止按钮状态机、插话气泡与并入状态、取消终态渲染；`types.ts` 同步。无新增运行时依赖。
- **测试**：后端补控制器/编排器单测与契约测试（插话在检查点合并、L2 拒绝、跨用户隔离、取消幂等、断连联动、取消后无 `result`、写操作不回滚且新 taskId 不重复写）；前端补状态机与帧渲染测试/类型检查。
- **配置/文档**：可能新增插话队列容量、合并检查点开关等配置（给默认值，不破坏既有 `agent.dialogue.*`）；更新 README「思考过程展示（SSE）」「接口」章节。不涉及端口、部署拓扑、数据库/Redis 结构变更；活动轮状态仅内存，不持久化。
