# Tasks

## 1. 模型通道真流式（core）

- [x] 1.1 `ModelGateway`/`RawModelGateway` 新增 `streamChat(messages, options, onDelta)`，默认实现调用 `chat` 并回调单段内容；`GuardedModelGateway` 入站守门后委托流式调用并按最终响应审计一次；`DefaultAgentRuntime` 等其他调用方不受影响。验证：core 模块单测覆盖默认回退、守门拒绝时不调用下游、审计一次。
- [x] 1.2 `AnthropicMessagesGateway.streamChat` 以 `stream:true` 读取 SSE（`content_block_delta` 文本增量、usage、stop_reason），严格通道截断/空内容抛既有不完整异常；Newland 继承生效。验证：新增单测用 SSE 报文断言 `onDelta` 顺序、拼接文本与最终 `ModelResponse`。
- [x] 1.3 `MockRawModelGateway.streamChat` 输出协议 JSON `{"tool":null,"answer":"..."}` 并分片回调；保持 `[MOCK]` 答案文本与既有断言兼容。验证：单测断言多次 `onDelta` 拼接等于最终 `ModelResponse` 解析出的答案。

## 2. 运行时正文增量出口（runtime / core）

- [x] 2.1 `AgentRuntime` 增加流式正文回调（`delta`/`reset`，与 `ThinkingEvent` progress 并列），同步调用与同步 `/chat` 链路传空实现；`ChatTurnOrchestrator.streamReply` 透传。验证：`mvn -pl echannel-agent-app -am compile` 通过，既有单测不回归。
- [x] 2.2 `AgentScopeModelAdapter.doStream` 后台调用 `gateway.streamChat`，增量解析模型协议 JSON 的 `answer` 字段并逐片发出仅含新增文本的 `ChatResponse`，终帧带 finishReason/usage 且不重复文本；工具调用/非 JSON/seed 格式走终帧完整内容。验证：新增单测覆盖纯问答逐片增量、JSON 跨片转义、工具调用无增量、非 JSON 回退。
- [x] 2.3 `AgentScopeDialogueRuntime` 识别主 Agent `TextBlockDeltaEvent` 经正文回调实时外发；同轮已输出文本后又出现工具调用时发 `reset`；子 Agent 文本不外发；`AgentReply.text` 仍取 `AgentResultEvent` 完整正文。验证：新增单测覆盖逐片回调、工具轮 reset、子 Agent 忽略、降级路径不异常。
- [x] 2.4 增量路径日志只记长度/序号，不落正文全文。验证：代码评审 + 单测确认。

## 3. 默认 SSE 链路 `text-delta` 帧（app）

- [x] 3.1 `ChatStreamController` 把正文回调映射为 `event: text-delta, data: {"delta":"..."}`（`reset:true` 清空），保持 `thinking* → text-delta* → result` 顺序；缓存命中、心跳、`error` 帧逻辑不变。验证：扩展 `ChatStreamControllerTest`，断言帧顺序、缓存命中只发 `result`、降级时已发生增量先于 `result`。
- [x] 3.2 `DialogueReplayContractTest` 等既有契约测试通过：同步 `/chat`、幂等回放、断流回退语义不变。验证：`mvn -pl echannel-agent-app -am test` 全绿。

## 4. AG-UI 链路真增量（runtime）

- [x] 4.1 `AguiRuntimeEndpoint` 接收正文回调：首个片段前发 `TEXT_MESSAGE_START`（`messageId="msg-"+runId`），片段逐个发 `TEXT_MESSAGE_CONTENT{delta}`，结束发 `TEXT_MESSAGE_END`；`reset` 时结束旧 `messageId` 并在下一片段开启新 `messageId`；异常路径不悬挂 START。验证：扩展 `AguiRuntimeEndpointTest` 断言帧序列与 messageId 一致性。
- [x] 4.2 调整 `AguiEventMapper.reply`：正常流式已发增量的场景不再重复发送整段 CONTENT，仅发 `RUN_FINISHED`（outcome 不含正文）；降级/中断/缓存等无增量场景保留单帧整段 START+CONTENT+END。验证：mapper 单测覆盖两种场景的帧集合。

## 5. 前端增量追加与流式 Markdown（web）

- [x] 5.1 `types.ts` 的 `ChatStreamEvent` 增加 `text-delta` 事件类型；`client.ts` 的 `chatStream` 过滤集合加入 `text-delta`。验证：`npm run typecheck` 通过。
- [ ] 5.2 `ChatPanel.vue` 实现统一增量追加器：默认 SSE `text-delta` 与 AGUI `TEXT_MESSAGE_CONTENT` 都进入缓冲，用 `requestAnimationFrame`（回退 ~50ms 定时）合并后一次性更新 `item.text` 并重算 `renderMarkdown`；`reset`/新 `TEXT_MESSAGE_START` 清空本轮文本；本轮结束/组件卸载时 flush；终态以 `result.text` 覆盖（AGUI 按 D5 处理）。验证：本地 dev 联调，长回复流式渐进出现、终态无重复气泡。
- [ ] 5.3 自动滚动加贴底判断（距底约 40px 内才跟随，上翻不强制拉回）。验证：手动滚动联调观察，上翻期间视图稳定。
- [ ] 5.4 流式安全渲染验证：半截代码围栏、逐行到达的表格、含 `<script>`/`onerror` 的正文——过程不报错、最终 DOM 与一次性渲染一致、脚本不执行。验证：以固定分块喂入的前端手工用例（或组件测试）核对，`npm run build` 通过。

## 6. 端到端与回归

- [ ] 6.1 默认链路（`VITE_AGUI_ENABLED` 未开）与 AGUI 链路（开启）各做一轮端到端联调：多轮工具问答、纯问答、降级回复、中途断流手动重试、缓存命中回放，确认增量/终态/幂等/回退行为符合 specs。验证：两种模式联调记录（附日志摘要或前端实测）。
- [ ] 6.2 SSE 代理链路检查：本地 vite proxy 与网关对 `/chat/stream`、`/agui` 不缓冲（首帧及时到达），必要时在网关/nginx 配置确认 `proxy_buffering off`，结论记录到变更目录。验证：流式首帧在秒级到达浏览器。
- [ ] 6.3 全量回归：后端涉及模块 `mvn test` 与前端 `npm run typecheck && npm run build` 通过；更新受影响文档（如 `docs/` 中 SSE 帧/AGUI 事件说明，若存在）。验证：命令输出与文档 diff。
