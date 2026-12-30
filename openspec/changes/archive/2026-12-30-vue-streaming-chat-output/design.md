# Design

## Context

- Vue 前端 `echannel-agent-web`（Vue 3 + Vite + TypeScript + Element Plus）的 `ChatPanel.vue` 已通过 `api/client.ts → api/http.ts:httpStream` 消费 SSE，按空行分帧解析 `thinking`/`result`/`error`，并支持 `VITE_AGUI_ENABLED` 切换到 `aguiStream` 消费 `TEXT_MESSAGE_CONTENT` 等事件。
- 当前后端 `pyagent` 的 `/api/v1/chat/stream`（`pyagent/runtime/router.py`）只有 `thinking` 阶段帧与最后一次 `result` 帧；`/agui`（`pyagent/interop/agui.py`）的 `_reply_frames` 将完整正文放入单个 `TEXT_MESSAGE_CONTENT` 帧。因此 Vue 侧正文无法逐段出现。
- `pyagent/runtime/agent.py` 在 `run_turn` 末尾统一对 `final_text` 执行 `filter_user_text` 与追踪号后缀，所有用户可见文案边界在此收口；`model_gateway.py` 目前以非流式调用为主。
- 前端开发代理 `vite.config.ts` 仍指向遗留 Java 网关 `:8080`，而 Python 网关运行在 `:9080`（`pyagent/main.py`），网关对 `/api/agent`、`/api/runtime` 做 `StripPrefix=2` 进程内转发，并回显 CORS Origin。

## Goals / Non-Goals

**Goals:**
- 后端提供正文增量帧，Vue 对话页逐段流式渲染正文，最终结果帧对齐权威文本与元信息。
- 两条前端路径（默认 `/api/v1/chat/stream` 与可选 AG-UI `/api/runtime/agui`）都具备逐段渲染能力。
- 与既有 `chat-thinking-progress`、`agui-runtime-streaming`、`chat-response-traceability`、`web-request-timeout` 契约兼容。

**Non-Goals:**
- 不改造 `model_gateway.py` 为模型原生 token streaming（`.stream()` / Ollama `stream=True`）。
- 不新增「停止生成」按钮或更改会话/授权/写操作确认流程。
- 不改变 `result` 帧和 `/api/v1/chat` 的响应字段结构。

## Decisions

### 1. 增量帧从「已过滤的最终正文」切分，而非模型原始输出

`ChatService._run_turn` 在解构合并后统一执行 `filter_user_text(final_text)`，是用户可见正文的唯一收口点（`agent.run_turn` 的文本还会在之后被解构结果追加或覆盖，不能提前下发）。因此 `on_answer` 由 `ChatService.handle_turn` 透传至 `_run_turn`，仅在该收口点按块调用一次，保证增量帧与 `result.text` 同源、同序、同保密边界；`agent.py` 无需改动。切块规则：优先在至少 6 字符后按中文标点/换行切分，块长上限 24 字符，空文本不发帧；切块器由 `router.py` 与 `agui.py` 共用，避免两路口径漂移。

**备选方案**：在 `model_gateway` 直接接 `.stream()` 逐 token 推送。优点是首字延迟更低；缺点是需要处理 tool_calls 分片拼接、截断重试与空输出判定，且会改动 5 个 provider 的异常/计量语义。本次选择最小增量帧方案，契约上预留 `on_answer` 以便后续无缝替换为真实 token 增量。

### 2. `/api/v1/chat/stream` 新增 `answer` 帧，`result` 保持权威

`router.py` 的 `event_stream` 沿用 `asyncio.Queue`：`on_answer` 通过 `loop.call_soon_threadsafe(queue.put_nowait, ("answer", delta))` 入队，`worker` 完成后再入队 `("result", data)`，队列天然保证 `answer` 全部先于 `result`。帧格式沿用紧凑 JSON：`event: answer\ndata: {"delta":"..."}\n\n`；心跳与 `Cache-Control: no-cache` / `X-Accel-Buffering: no` 不变。同步 `/api/v1/chat` 与零帧幂等缓存命中路径不传 `on_answer`，行为不变。

**备选方案**：把正文塞进 `thinking` 帧。会破坏 `thinking` 的「≤20 汉字阶段摘要、不含正文」语义，并影响既有 `steps` 一致性断言，因此排除。

### 3. AG-UI 路径拆分为多帧 `TEXT_MESSAGE_CONTENT`

`agui.py::_reply_frames` 使用同一 `messageId`（`msg-<runId>`）按块发出多个 `TEXT_MESSAGE_CONTENT` 帧，随后 `TEXT_MESSAGE_END` 与 `RUN_FINISHED`；`outcome.interrupts[].prompt` 仍携带完整文本。前端 `runAguiTurn` 已按 `event.delta` 累加，仅需在 `RUN_FINISHED` 时清除流式态，无需重写事件映射。

### 4. Vue 渲染与错误保留策略

- `src/types.ts` 的 `ChatStreamEvent` 与 `src/api/client.ts::chatStream` 增加 `answer` 帧类型；`ChatPanel.vue` 在 `answer` 回调中 `item.text += event.data.delta` 并滚动到底部，标记 `item.streaming = true`，渲染流式光标。
- `result` 回调调用 `applyResult`：以 `data.text` 覆盖 `item.text` 实现权威对齐，落地 `meta`、清除 `streaming`、自动收起思考过程。
- `applyError` 改为保留已渲染正文，将错误文案写入 `Item.errorMessage` 并单独展示，避免断流时清空已输出内容；「重试」按钮沿用原 `item.retry` 与 `X-Task-Id` 幂等语义。
- 将「零帧回退同步」的判定由 `gotThinking` 扩展为 `gotAnyFrame`（thinking/answer 任一），防止仅收到正文增量就断流时重复调用同步接口产生第二条助手气泡。
- `VITE_AGUI_ENABLED` 默认值维持 `false`，两条路径均支持增量渲染，不改变既有中断恢复默认行为。

### 5. 前端出口对齐 Python 网关

`vite.config.ts` 中 `/api` 代理目标由 `http://localhost:8080` 改为 `http://localhost:9080`（保留 `VITE_GATEWAY_URL` 覆盖能力），`echannel-agent-web/README.md` 同步说明；跨域直连时可设置 `VITE_GATEWAY_URL=http://localhost:9080`（网关已回显 Origin 与 `X-Trace-Id`）。

## Risks / Trade-offs

- **[首字延迟不变]**：当前分块来自已生成完毕的最终文本，用户看到的是「快速流式铺展」而非真正的逐 token 生成。→ 缓解：阶段进展 `thinking` 仍实时推送；`on_answer` 回调契约已就绪，后续切换模型原生 streaming 不需改前端。
- **[Markdown 增量渲染抖动]**：表格/代码块未闭合时 `marked` 可能出现短暂结构变化。→ 缓解：切块优先按标点与换行边界；流式态显示光标，最终结果帧落地后以完整文本渲染一次。
- **[增量与最终结果不一致]**：截断重试或内容覆盖时已显示增量可能与 `result.text` 不同。→ 缓解：`applyResult` 始终以 `result.text` 覆盖，禁止追加式永久保留。
- **[编码与缓冲]**：中文多字节字符跨 TCP 分片、Nginx/代理缓冲会破坏流式效果。→ 缓解：`httpStream` 已使用 `TextDecoder('utf-8', {stream: true})` 与空行分帧；后端保留 `X-Accel-Buffering: no` 与 15s 心跳。
- **[断流重放写操作]**：中途断流后自动回退同步可能重复执行授权写。→ 缓解：仅在零帧时回退，`gotAnyFrame` 后只展示可读错误与追踪号，由用户按同一 `X-Task-Id` 手动重试。

## Migration Plan

1. 后端先发布：新增 `answer` 帧与 AG-UI 多帧 `TEXT_MESSAGE_CONTENT`；旧前端忽略未知 `answer` 帧仍可正常工作。
2. 前端随后发布：接入增量渲染、代理指向 `:9080`；如需并行 A/B，可通过 `VITE_GATEWAY_URL` 指回旧网关。
3. 回滚：前端回退静态产物即可；后端保留 `answer` 帧不影响旧前端，`result` 契约未变。
4. 验收：`npm run typecheck && npm run build`，`pytest tests/test_runtime.py tests/test_interop.py`，并用 `mock` provider 端到端确认 Vue 页面逐段输出、元信息落地与断流提示。
