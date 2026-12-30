# Design

## Context

当前 Vue 前端只有 `echannel-agent-web/src/components/ChatPanel.vue` 消费后端流，数据通路为 `api/http.ts` 的 `httpStream`（`fetch` + `ReadableStream` 按 `\n\n` 分帧、忽略 `:` 注释心跳、解析 JSON、统一注入 `X-Trace-Id`/`X-User-Id`/`X-Task-Id` 与超时）。后端实际提供两条 SSE 契约：

1. 默认 `POST /api/agent/api/v1/chat/stream`（`ChatStreamController`）：帧名 `thinking`（`ThinkingStep{seq,phase,summary,elapsedMs}`）、`result`（与同步 `/api/v1/chat` 同构的 `ChatResponse`）、`error`（`{message,traceId}`），每 15 秒心跳注释帧。
2. 可选 `POST /api/runtime/agui`（`AguiRuntimeEndpoint` + `AguiEventMapper`）：`RUN_STARTED`、`REASONING_MESSAGE_START/CONTENT/END`、`CUSTOM`（`name=phase`，`value={phase,seq}`）、`TOOL_CALL_START/END`、`TEXT_MESSAGE_START/CONTENT/END`、`RUN_FINISHED`（`outcome` 含 `status/traceId/interrupts`）、`RUN_ERROR`。每个 `ThinkingEvent` 会先发 `REASONING_MESSAGE_CONTENT(summary)` 再发 `CUSTOM(phase, seq)`；最终回复以单个 `TEXT_MESSAGE_CONTENT(text)` 后接 `RUN_FINISHED` 送达。

现状缺口：`api/client.ts` 仅转发 `thinking|result|error`；`ChatPanel.vue` 的默认 SSE 分支把 `thinking` 塞进折叠区且未展示 `phase`/`elapsedMs`，正文只在 `result` 帧出现；AG-UI 分支只处理 `REASONING_MESSAGE_CONTENT`、`TEXT_MESSAGE_CONTENT`、`RUN_FINISHED`、`RUN_ERROR`，忽略 `CUSTOM`、`TOOL_CALL_*`、`RUN_STARTED` 与 `*_START/END`。`VITE_AGUI_ENABLED` 在 `.env.development` 未设置，默认走默认 SSE 分支。

## Goals / Non-Goals

**Goals**

- 两条后端流的所有有效帧都被前端按语义实时消费并呈现，阶段序号、阶段标识、摘要与耗时逐帧可见，加载态跟随最新阶段更新。
- AG-UI 文本增量逐帧追加到同一条助手气泡；`result`/`RUN_FINISHED` 负责补齐元信息与中断确认，不覆盖、不重复展示正文。
- 流帧解析成为独立可测的纯函数，页面组件只负责状态映射与渲染。

**Non-Goals**

- 不修改后端 SSE 帧格式、心跳周期、限流、幂等与写授权语义；不新增后端流式文本增量帧。
- 不改变 `VITE_AGUI_ENABLED` 默认值（仍为关闭），不合并两条后端契约。
- 不改动 `httpStream` 的建连超时与断流回退策略（服务端 SseEmitter 超时兜底已存在）。
- 不把阶段摘要、心跳注释、未知扩展事件或内部工具标识拼入助手正文。

## Decisions

**D1：前端消费侧归一化，不动后端协议**

- 新增 `echannel-agent-web/src/api/streamFrames.ts`（纯函数、无 Vue 依赖）：把 `(event, data)` 归一为统一 `StreamEffect`：`{ thinking?: ThinkingStep; textDelta?: string; meta?: ChatResponse; interrupt?: AguiInterrupt | null; error?: ApiError; loading?: string; phase?: { phase: string; seq: number } }`。
- 默认 SSE 与 AG-UI 各自提供 `normalizeChatStreamFrame` / `normalizeAguiFrame`，未知帧返回空效果（忽略）。
- 备选：在后端统一两条流为单一协议。否决——会改变既有客户端契约与多规格测试面，超出「检查前端 Vue 页面」的范围。

**D2：AG-UI `CUSTOM` 阶段帧与 `REASONING_MESSAGE_CONTENT` 的配对去重**

- 后端对同一 `ThinkingEvent` 先发 `REASONING_MESSAGE_CONTENT(summary)`，再发 `CUSTOM(name=phase, value={phase,seq})`。前端在 `REASONING_MESSAGE_CONTENT` 时按 `messageId` 记录一条待定阶段条目（内容为摘要），在 `CUSTOM` 到达时按 `seq` 回填 `phase` 与 `elapsedMs`，保证每条思考阶段只出现一次且带阶段标识与序号。
- 若只收到 `REASONING_MESSAGE_CONTENT` 而无后续 `CUSTOM`，仍保留该阶段条目（phase 默认 `ANSWER`），避免丢阶段。
- `REASONING_MESSAGE_START/END`、`TEXT_MESSAGE_START/END`、`TOOL_CALL_START/END`、`RUN_STARTED` 只更新加载态文案/阶段提示，不生成正文或空白阶段条目；`RUN_FINISHED` 构造 `meta`（与当前 `runAguiTurn` 同构，`status` 与 `interrupt` 按 `outcome.interrupts` 判定）并自动收起思考区。

**D3：默认 SSE 阶段呈现与正文时机**

- `thinking` 帧按 `seq/phase/summary/elapsedMs` 逐条追加到思考区并更新 `loadingSummary`；模板显示 `phase` 与耗时，不再只显示摘要。
- `result` 帧用 `applyResult` 补齐正文与 `meta` 并自动收起；此路径后端不推送正文增量，不虚构逐字输出。
- `error` 帧沿用 `ApiError` 展示；心跳注释帧在 `httpStream.dispatchFrame` 已忽略。

**D4：保持单气泡、幂等与回退语义**

- `runTurn` 的 `gotThinking`/`gotResult` 判定与「未收到任何阶段帧才自动回退同步 `/api/v1/chat`、已收到阶段帧后中断只展示可读错误与 traceId」规则不变；`taskId`、`traceId` 与 `activeStream.abort()` 不变。
- `resumeInterrupt` 沿用同一 `threadId` 与 `resume[]`，清空本轮正文/思考后重新逐帧渲染；`RUN_FINISHED` 后不重复覆盖已展示正文。

**D5：验证策略**

- 纯函数单测用 Node 22 内置 `node --test` 直接加载 `.ts`（无需新增测试框架依赖），覆盖：默认 SSE 三类帧与心跳、AG-UI 全帧类型、`CUSTOM` 与 `REASONING_MESSAGE_CONTENT` 去重配对、未知帧忽略、文本增量顺序与不重复。
- 页面层以 `npm run typecheck` 与 `npm run build` 保证类型与构建；再以真实后端（local profile）或浏览器自动化验证两种 `VITE_AGUI_ENABLED` 取值的逐帧展示、自动收起、断流回退与单气泡语义。

## Risks / Trade-offs

- [AG-UI `CUSTOM` 与 `REASONING_MESSAGE_CONTENT` 乱序或缺帧] → 以 `messageId`/`seq` 宽松配对，缺 `CUSTOM` 时保留摘要并回退 `phase=ANSWER`，不丢阶段也不报错。
- [后端未来把 `TEXT_MESSAGE_CONTENT` 改为多帧增量] → 前端按追加语义实现且 `RUN_FINISHED` 不覆盖正文，天然兼容单帧全量与多帧增量。
- [逐帧更新触发频繁重渲染] → 仅在有效帧（有文本增量或阶段变化）时修改响应式状态，生命周期帧不改正文；长文本由 `nextTick` + 滚动到底部控制。
- [2 条流并行消费逻辑漂移] → 用统一纯函数归一化层隔离解析与渲染，`ChatPanel.vue` 只消费 `StreamEffect`。

## Migration Plan

1. 实现流帧归一化纯函数与单测；确认全部后端帧类型有对应用例。
2. 将 `api/client.ts`、`api/agui.ts` 与 `ChatPanel.vue` 接入归一化层，补齐阶段/耗时展示与 AG-UI 文本增量渲染；运行 typecheck、build 与单测。
3. 实机验证默认 SSE 与 AG-UI 两种模式的逐帧展示、中断回退与自动收起；同步 README 中前端流式展示口径。
4. 回滚：仅前端文件改动，按 git 回退即可；后端与后端契约零改动，不存在数据迁移。

## Open Questions

- 无（关键取舍已在 proposal 与 D1/D2 中确定：不改后端协议、不翻转 AG-UI 默认开关）。
