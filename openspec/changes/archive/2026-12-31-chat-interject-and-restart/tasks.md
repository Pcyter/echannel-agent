# Tasks

## 1. 框架行为验证与运行时控制抽象

- [x] 1.1 用最小测试锁定 AgentScope 2.0.5 `Agent#interrupt()` 与 `Agent#interrupt(Msg)` 在 legacy `ReActAgent` 和 `HarnessAgent` 上的真实行为（流内继续或需重入、事件序列、`REQUEST_STOP` 形态），把结论写入 `design.md` D4 备注；验证方式：`mvn -q -pl echannel-agent-runtime -Dtest=AgentInterruptProbeTest test` 通过并产物含结论
- [x] 1.2 在 `echannel-agent-core` 新增 `TurnControl`、`InterjectionUpdate`/`InterjectionState` 值对象与 `AgentRuntime#invokeStream(request, context, progress, control, interjectionSink)` 默认重载（默认委托旧方法）；验证方式：新增单元测试覆盖默认回退路径，`mvn -q -pl echannel-agent-core test` 通过
- [x] 1.3 在 `AgentProperties` 增加 `agent.dialogue.interjection-enabled`（默认 true）与 `interjection-queue-capacity`（默认 8）并绑定配置；验证方式：配置绑定单测断言默认值与覆盖值，`mvn -q -pl echannel-agent-runtime -Dtest=AgentPropertiesTest test` 通过

## 2. 运行时取消与插话合并

- [x] 2.1 改造 `AgentScopeDialogueRuntime` 消费 `streamEvents` 的链，持有订阅 `Disposable`，实现 `TurnControl.cancel()`（置标志 + dispose + 触发底层 `Agent#interrupt()`）并把取消识别为独立结果而非异常降级；验证方式：单测模拟慢流取消，断言在调用安全边界终止、不产生「模型通道异常」文案、不写会话 assistant 消息
- [x] 2.2 实现插话入队与检查点排空：`TurnControl.interrupt(text)` 调用 `Agent#interrupt(userMsg)`，运行时在 `REQUEST_STOP`/模型调用/工具结果边界排空队列并以同一 `RuntimeContext`/`AgentState` 重入 `streamEvents`，连续多条按序合并；验证方式：使用可控模型桩在工具执行中注入两条插话，断言下一次模型调用输入包含原输入、工具结果与两条插话且顺序正确
- [x] 2.3 插话的安全边界：合并前复用既有体积上限、L2 拦截与脱敏逻辑，被拒插话不进入上下文并返回可读原因；验证方式：单测覆盖超长插话、L2 命中和正常插话三种情况，断言上下文消息列表
- [x] 2.4 无检查点/已生成最终答复时把未合并插话标记 `UNMERGED` 并随终态回传；验证方式：单测在最终答案产出后注入插话，断言返回未并入状态且不撤回已生成结果
- [x] 2.5 取消与结果竞争：对正常运行与取消同时发生的场景做并发单测，断言只产生一个终态、取消后不再回调阶段事件；验证方式：`AgentScopeDialogueRuntimeTest` 新增并发用例连续运行通过

## 3. 活动轮注册、取消/插话端点与 SSE 帧

- [x] 3.1 在 `ChatTurnOrchestrator` 增加活动轮注册表（键 `userId|sessionId|taskId`）、插话队列、单终态 CAS（`result`/`error`/`cancelled`）与 `writeOccurred` 标记，并提供 `interject(userId, sessionId, taskId, input)`、`cancel(userId, sessionId, taskId, reason)`、`register/unregister` 方法；验证方式：编排器单测覆盖命中、跨用户隔离、重复取消、终态后取消返回无活动轮
- [x] 3.2 新增 `ChatTurnControlController` 暴露 `POST /api/v1/chat/turns/cancel` 与 `POST /api/v1/chat/turns/interject`，按 `X-User-Id` 隔离并返回统一信封；验证方式：`MockMvc` 单测覆盖正常、无活动轮幂等、跨用户、被安全策略拒绝四种响应
- [x] 3.3 改造 `ChatStreamController`：登记/注销活动轮，`onCompletion/onError/onTimeout` 与心跳写失败联动 `cancel(CLIENT_DISCONNECTED)`，通过串行帧发送器输出 `interjection-accepted`、`interjection-applied`、`cancelled`，终态后不写其他帧；验证方式：`ChatStreamControllerTest` 覆盖断连取消、取消单终态、插话帧顺序与旧帧兼容
- [x] 3.4 同步 `/api/v1/chat` 路径保持不注册活动轮、不改变请求响应，运行旧 `invokeStream` 默认路径；验证方式：既有 `ChatControllerTest` 全部通过且无新增行为断言失败
- [x] 3.5 对齐在途 `frontend-chat-streaming-markdown`：确认 `text-delta` 是否已归档并复用它作为正文帧，三帧类型合并进 `ChatStreamEvent` 联合；验证方式：检查 `openspec/changes/frontend-chat-streaming-markdown` 状态并在契约测试中同时断言 `text-delta` 与本变更帧不冲突
- [x] 3.6 文档更新 README「接口」「思考过程展示（SSE）」与配置表，说明新增端点、帧、取消不回滚与 a2a 降级口径；验证方式：README diff 覆盖端点表、事件表、`interjection-*` 配置与回滚说明

## 4. a2a 运行模式传播与降级

- [x] 4.1 `A2aAgentRuntime` 与 `A2aRuntimeEndpoint` 增加取消/插话控制转发（按 `A2aProtocol` 既有 JSON-RPC 约定登记可选方法），运行时端挂载本机活动轮控制；验证方式：`A2aRuntimeEndpointTest` 覆盖取消与插话方法调用，`HttpJsonRpcA2aClient` 契约测试覆盖新方法
- [x] 4.2 对端未实现控制方法时返回明确中文「当前运行模式暂不支持补充/停止」降级结果，且取消保证客户端断连使运行时订阅释放；验证方式：桩对端返回 method not found 的单测断言可读文案与无异常堆栈外泄

## 5. 前端插话与中断重开

- [x] 5.1 `api/http.ts` 与 `api/client.ts` 增加 `interject`、`cancelTurn` 方法与 `interjection-accepted`/`interjection-applied`/`cancelled` 事件透传，`types.ts` 扩展 `ChatStreamEvent` 与条目类型；验证方式：`npm run typecheck` 通过并补 client 层解析单测
- [x] 5.2 改造 `ChatPanel.vue` 生成期间输入与按钮状态机：允许输入、区分「插话发送」「停止」「停止并重发」，取消后不触发同步 `/chat` 回退；验证方式：手工在 local profile 验证生成中插话、仅停止、停止并重发三条路径，且 `npm run build` 通过
- [x] 5.3 实现插话气泡与三态展示（待并入/已并入/未并入），终态到达时把未处理插话标「未并入」并提供作为下一轮发送；验证方式：前端组件/交互测试或手工会话记录显示三态切换且不新增空白助手气泡
- [x] 5.4 实现取消终态渲染：保留已到达正文与思考过程、显示「已停止」与 `writeOccurred` 提示文案、「重新发送」使用原输入新 `taskId`、「编辑后重发」回填输入框；验证方式：手工取消含部分正文的轮次并重发，确认不覆盖已有内容和只产生一条终态
- [x] 5.5 AG-UI 通道开启时给出「当前通道不支持服务端停止/插话」的明确提示而非静默假装成功；验证方式：`VITE_AGUI_ENABLED=true` 下手工点击停止与插话观察提示，默认关闭时行为不受影响
- [x] 5.6 前端类型检查、构建与后端完整测试；验证方式：`mvn -q test`、`cd echannel-agent-web && npm run typecheck && npm run build` 均通过

## 6. 集成验收

- [ ] 6.1 在 local profile 单实例（embedded + harness）走通「长回答中插话并入、显式停止、停止并重发、关闭面板断连取消、L2 插话被拒、重开不重复写需求」并记录验收输出；验证方式：`scripts/e2e-smoke` 相关断言或新增脚本化步骤全部通过，日志可见 `interjected`/`cancelled` 事件与 traceId
- [x] 6.2 执行 `openspec validate chat-interject-and-restart --strict` 并修正规格/设计/任务一致性问题；验证方式：校验通过且 `openspec status --change chat-interject-and-restart` 所有必选工件为 done
