# Design

## Context

见 `proposal.md` 的 Why。当前两条 SSE 链路都无正文增量：

- 默认链路 `ChatStreamController#stream`（`POST /api/v1/chat/stream`）调用 `ChatTurnOrchestrator#streamReply` → `AgentRuntime#invokeStream(req, ctx, Consumer<ThinkingEvent>)`。`AgentScopeDialogueRuntime` 内部已在消费 `agent.streamEvents(...)` 这个 `Flux<AgentEvent>`，但 `ThinkingRecorder#accept` 只把阶段/工具事件映射为 `ThinkingEvent`，文本事件被忽略，最终用 `AgentResultEvent.getResult()` 的完整 `Msg` 收口；控制器只发 `thinking` 与最终 `result` 两帧。
- AGUI 链路 `AguiRuntimeEndpoint` 复用同一个 `invokeStream`（只传思考回调），结束后 `AguiEventMapper.reply` 把完整 `AgentReply.text()` 放进**单个** `TEXT_MESSAGE_CONTENT` 帧。
- 前端 `ChatPanel.vue` 已用 `marked(gfm,breaks)+DOMPurify` 对 `item.text` 做 `v-html` 渲染；默认 SSE 的 `ChatStreamEvent` 只有 `thinking|result|error`，AGUI 分支已会 `item.text += event.delta`（但后端只给一次整段）。

已核实 AgentScope `agentscope-core:2.0.5` 提供 `io.agentscope.core.event.TextBlockDeltaEvent`（`getReplyId()/getBlockId()/getDelta()`）以及 `TextBlockStartEvent/EndEvent`、`ToolCallStartEvent/EndEvent`、`ModelCallStartEvent/EndEvent`、`AgentResultEvent`；框架 `ReasoningContext.processChunk` 会把每个增量 `ChatResponse` 里的 `TextBlock` 累加并经 `TextBlockDeltaEvent` 发出。

**关键事实（实施前核对）**：现有模型层全是阻塞调用——`AgentScopeModelAdapter.doStream` 同步调用 `gateway.chat(...)` 后 `Flux.just(单个响应)`；`ModelGateway`/`RawModelGateway` 只有同步 `chat`；`AnthropicMessagesGateway` 用 `RestClient` 阻塞取完整响应；默认 provider 为 `mock`。因此 `TextBlockDeltaEvent` 不会逐 token 到达。用户已确认按**端到端真流式**实现：模型通道层新增流式能力，运行时/SSE/AGUI/前端逐级透传。

约束：Java 8/17 以工程现有编译级别为准（代码已用 record、虚拟线程，按现状）；保持 `result` 帧/`AgentReply` 为权威结果，增量只负责体验；不破坏同步 `/chat`、幂等回放、中断恢复与既有测试契约。

## Goals / Non-Goals

**Goals:**

- 模型最终正文在两条 SSE 链路（默认 `/chat/stream`、AGUI）上都能逐片段到达并渐进渲染。
- 增量严格限定为“最终呈现给用户的正文”，不把 ReAct 中间话术、思维链、工具入参、子 Agent 文本泄漏出去。
- 增量丢帧/重复时，最终 `result`/终态能把前端状态校准到唯一正确回复。
- 高频 delta 下前端 Markdown 重渲染与滚动不卡顿，半段 Markdown 不炸版，且全程经过 DOMPurify。

**Non-Goals:**

- 不做 token 级计费/逐字打字机精确时长控制；不引入代码高亮、数学公式、Mermaid 流式增量（Mermaid 仍只在既有 `WorkflowApprovalCard` 等位置按完整文本渲染）。
- 不改变 ReAct/工具授权/会话与历史落库结构；不把增量写入会话历史（历史仍由最终结果落库后回填）。
- 不统一两条后端链路的协议（默认自定义 SSE 帧与 AGUI 事件并存），仅各自补齐增量能力；不改变 `VITE_AGUI_ENABLED` 默认值与端口/部署拓扑。
- 不改造 RDMP/Graph 等非对话视图。

## Decisions

### D0：模型通道层以回调式 `streamChat` 支持真流式，默认单段回退

`ModelGateway`/`RawModelGateway` 新增 `ModelResponse streamChat(messages, options, Consumer<String> onDelta)`（阻塞式调用，边读边回调）；默认实现调用 `chat` 并回调唯一整段内容并用完整 `ModelResponse` 返回，故未改造的通道（DashScope/Ollama/Agnes 等）行为不变。core 不引入 Reactor，流式以阻塞读 + 回调完成：

- `GuardedModelGateway.streamChat`：与 `chat` 相同的入站逐条守门/脱敏（不通过即拒绝，不调用下游），流式结束后按聚合响应审计一次。
- `AnthropicMessagesGateway.streamChat`：`RestClient.exchange` 读 `stream:true` 的 SSE `data:` 行，解析 `content_block_delta` 的 `text_delta` 透传 `onDelta`，累计 usage/stop_reason；缺失凭据抛 `ModelInvocationException`；严格通道截断/空内容仍抛 `ModelOutputIncompleteException`。Newland 继承获得流式。
- `MockRawModelGateway.streamChat`：输出协议 JSON `{"tool":null,"answer":"..."}` 并分片回调，本地开箱可演示流式（既有断言 `[MOCK]` 文本的测试不受影响，因为 answer 文本仍含 `[MOCK]`）。
- `AgentScopeModelAdapter.doStream`：在后台虚拟线程调用 `gateway.streamChat`，用增量协议解析器从流中提取 `answer` 字符串的值（处理 JSON 转义与边界），逐片发出仅含新增文本的 `ChatResponse`（`TextBlock` 为增量），流结束发终帧（空内容 + `finishReason`/usage/metadata）；工具调用 JSON 或非 JSON/seed 格式不增量，终帧用既有 `toChatResponse` 生成完整内容或 `ToolUseBlock`，保证不重复累加文本。

### D1：在运行时增加独立的“正文增量出口”，与 ThinkingEvent 回调并列

在 `AgentScopeDialogueRuntime` 内新增一个正文片段接收器（建议 `Consumer<String> answerDelta`，或引入同时承载 `progress` 与 `answerDelta` 的轻量监听器对象以避免 `invokeStream` 三参/四参膨胀）。`AgentRuntime` 接口的 `invokeStream` 增加该参数；同步 `invoke` 与 `ChatController` 传 `null`/空实现，行为不变。

- 备选 A：复用 `ThinkingEvent` 增加 `TEXT` phase。否决：思考事件有 20 字截断、去重与步数上限（`ThinkingRecorder.limit/emit`），语义与正文不同，混用会截断正文。
- 备选 B：控制器直接订阅 AgentScope `Flux<AgentEvent>`。否决：会把框架事件类型泄漏到 app 层，且绕过运行时已有的来源分级过滤与 ReAct 收口。

### D2：只转发“最终答案文本块”，工具轮过渡文本以重置信号纠正

`AnswerStream`（或等价回调对）提供 `delta(String)` 与 `reset()`。在 `ThinkingRecorder.accept` 中：

1. 仅处理 `source` 为空的主 Agent 事件；`delegated`（子 Agent）事件一律忽略其文本（沿用现有来源分级）。
2. 非 delegated 的 `TextBlockDeltaEvent`：把 `getDelta()` 经 `delta` 实时外发，并标记当前模型轮已流式输出文本。
3. 同轮收到 `ToolCallStartEvent` 且已流式输出文本时：调用 `reset()`（前端清空已显示的过渡文本；AGUI 结束旧 `messageId` 并在下一个片段开启新 `messageId`），避免把工具轮过渡话术当最终正文。
4. `ModelCallStartEvent`/`ModelCallEndEvent`/工具调用后重置“本轮已输出”标记。
5. 最终仍以 `AgentResultEvent.getResult()` 提取的完整正文作为 `AgentReply.text()`；前端在终态以结果覆盖增量，保证一致性。

采用协议 JSON 流式解析（D0）时，工具调用响应本身不含 `answer`，不会产生增量；`reset` 是面向其他输出格式的安全网。

### D3：默认 SSE 新增 `text-delta` 帧，`result` 保持权威

`ChatStreamController` 在既有 `thinking` 与 `result` 之间发送：

```
event: text-delta
data: {"delta":"..."}
```

（字段最小化：`delta` 为新增文本；`reset:true` 表示丢弃已显示的本轮增量文本。如排查需要可加单调 `seq`，但前端不以 seq 做强制补齐。）控制器把 D1 的 `answerDelta`（含 `delta`/`reset`）接到 `send(emitter,"text-delta",…)`。心跳、异常帧 `error`、缓存命中直接 `result` 等逻辑不变；缓存回放不补造增量（允许只有 `result`）。

- 帧顺序约束：`thinking*` → `text-delta*` → `result`（降级时为已发生的 `thinking*`、可能的 `text-delta*` → `result(降级)`）；`result` 之后不再发帧。

### D4：AGUI 链路把增量映射为同 messageId 的多个 TEXT_MESSAGE_CONTENT

`AguiRuntimeEndpoint` 给 `invokeStream` 传入正文回调，回调内通过 `AguiEventMapper` 产出并发送 `TEXT_MESSAGE_START`（首个片段前，按 `messageId="msg-"+runId`）→ 多个 `TEXT_MESSAGE_CONTENT{delta}` → `TEXT_MESSAGE_END`（结束时）。`AguiEventMapper.reply` 调整为：中断/降级/缓存等无增量场景保留“单帧 START+整段 CONTENT+END”；正常流式场景不再重复发送整段正文 CONTENT，只发送终态 `RUN_FINISHED`（其 outcome 不含正文，避免与增量重复）。需保证 START/END 恰好一次，异常路径由 `RUN_ERROR`/`RUN_FINISHED` 收口且不产生悬挂的 START。

### D5：前端统一“增量追加 + 节流渲染 + 终态覆盖”

`ChatPanel.vue`：

- `Item` 增加非响应式或浅响应的增量缓冲字段（如 `deltaBuffer`、`renderPending`），`text` 仍为当前已提交展示文本，避免高频深层响应。
- 默认 SSE：`ChatStreamEvent` 增加 `{event:'text-delta'; data:{delta:string}}`，收到后进入同一追加器；AGUI 分支把 `TEXT_MESSAGE_CONTENT` 的 `event.delta` 送入同一追加器（替换当前直接 `item.text +=` 的逐帧全量 marked parse）。
- 渲染调度：用 `requestAnimationFrame`（不可用时退化为约 50ms 定时）合并同一帧/时间窗内的多个 delta，一次性 `append` 到 `item.text` 并重算 `renderMarkdown`；组件卸载或本轮结束时 flush。
- Markdown：继续 `marked.parse(text,{gfm:true,breaks:true})` → `DOMPurify.sanitize`，不要为流式引入增量 markdown parser（半段语法由 marked 容错输出，未闭合代码块会作为代码块/文本渲染）。对超长回复设置渲染上限保护（如仅对当前流式气泡节流；历史列表沿用现有渲染）。
- 自动滚动：沿用 `listRef.scrollTop`，但先判断用户是否贴近底部（距底阈值，如 40px）；贴底才 `scrollToBottom`，上翻时不强制拉回。
- 终态对账：默认链路 `applyResult` 已用 `data.text` 整体赋值，天然覆盖；AGUI 在 `RUN_FINISHED` 若 outcome/meta 带最终文本则覆盖，否则以增量拼接为准（当前 AGUI outcome 不含 text，保持拼接结果，仅在异常/降级时用错误或回复文本替换，避免重复气泡）。
- `text-delta` 不进入思考区、不写 `thinking`；历史回填路径不变。

### D6：安全与保密

增量片段与最终文本走同一 DOMPurify 净化；后端 D2 保证不把 `ThinkingBlockDeltaEvent`（思维链）、工具入参 `ToolCallDeltaEvent`、子 Agent 文本外发。新增帧不携带 traceId 之外的内部字段；日志对 delta 只记录长度/序号，不打印全文（避免敏感正文入日志，与现有脱敏口径一致）。

## Risks / Trade-offs

- [ReAct 中间话术被误当正文，出现“半句思考 + 最终答案”重复] → 协议 JSON 工具调用不含 `answer` 不产生增量；同时 D2 工具调用时发 `reset()` 清空已显示过渡文本；终态用 `result.text` 覆盖，保证最终一致。
- [模型通道不支持流式（DashScope/Ollama/Agnes）] → 默认 `streamChat` 回退为单段 `chat` 回调，仍能走完整链路（一次 `text-delta` 或直接终态），客户端兼容零增量。
- [SSE 分片解析边界/转义错误] → 增量解析器专门处理 `\" \\ \n \uXXXX` 与字符串边界，单测覆盖跨分片转义与多字节字符；解析失败回退完整结果。
- [流式下严格通道截断/重试语义] → 已流出部分文本后截断不再重试，按 `ModelOutputIncompleteException` 走既有降级；前端终态以降级结果覆盖，不产生悬挂连接。
- [AgentScope 事件 id 关联字段在 2.0.5 不稳定] → 退化为“仅最后模型轮文本 + 终态前缀校正”，不依赖跨事件 id 强关联；以 `AgentResultEvent` 为最终权威。
- [高频 delta 导致 marked 全量重解析卡顿] → rAF/时间窗合并 + 缓冲；必要时仅在流结束做完整 parse、流式中用轻量转义/分段渲染（作为性能备选，不改变对外契约）。
- [半段 Markdown（未闭合围栏/表格）视觉跳动] → 依赖 marked 容错 + 节流；为未闭合代码块补样式兜底；验收用固定的“分块喂入”用例比对最终 DOM 与一次性渲染一致。
- [两条链路行为漂移] → 共用同一运行时回调与同一前端追加器；契约测试分别覆盖帧顺序与终态；不强行合并协议。
- [缓存命中/中断恢复没有增量] → 允许仅 `result` 或单帧 CONTENT，前端必须兼容“零增量直接终态”，现有回退与幂等测试保持通过。
- [SSE 经网关/代理缓冲导致“伪一次性”] → 控制器已设 `X-Accel-Buffering:no`、`Cache-Control:no-cache` 与 15s 心跳；部署侧需确认网关/nginx 对 `/api/**/chat/stream`、`/agui` 关闭 `proxy_buffering`（列入发布检查，不改架构）。

## Migration Plan

1. 后端先加运行时回调与默认 SSE `text-delta`（可独立测试），再做 AGUI 增量映射；均为新增帧/新增可选参数，旧前端忽略未知事件不受影响。
2. 前端接 `text-delta` 与 AGUI delta 追加器并加节流；前后端可分别提交、联合联调。
3. 回滚：后端停止发送新增帧（或前端忽略）即可回到“`result` 一次性展示”，无数据迁移、无配置键破坏；前端回退版本亦兼容旧后端（无 `text-delta` 时保持终态整段渲染）。
4. 发布检查：确认网关/反向代理对 SSE 路径关闭缓冲；验证默认链路与 `VITE_AGUI_ENABLED=true` 两种模式。

## Open Questions

- 生产部署中网关/nginx 对 SSE 路径的 `proxy_buffering` 当前配置需在实施时核对（属于环境检查，不影响代码契约）。
- 是否需要为 `text-delta` 增加单调 `seq` 以支持前端检测丢帧：当前倾向不加（最终 `result` 对账已足够），若联调发现代理会乱序/丢帧再评估。
