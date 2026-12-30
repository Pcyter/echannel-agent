# Proposal

## Why

现有 Vue 对话页 `ChatPanel.vue` 已通过 `httpStream` 消费后端 SSE，但只实时展示 `thinking` 阶段摘要；助手正文在 `result` 帧一次性整体替换，用户在模型生成期间看不到文字逐步出现。后端 `pyagent` 的 `/api/v1/chat/stream` 与 `/agui` 目前也只在处理完成后把整段正文作为单帧发出，前端无法逐段渲染。需要让 Vue 页面真正以流式方式输出后端返回的内容，同时不破坏既有思考过程、元信息、幂等与断流回退契约。

## What Changes

- 后端 `/api/v1/chat/stream` 在既有 `thinking` 帧之外新增 `answer` 正文增量帧，按块推送可展示的回复文本；`result` 帧仍保持与同步 `/api/v1/chat` 完全同构，作为本轮最终权威结果。
- 后端 `/agui` 将原本单帧的 `TEXT_MESSAGE_CONTENT` 拆为同 `messageId` 的多帧 `delta` 增量，最后仍以 `RUN_FINISHED` 结束。
- Vue 前端 `ChatPanel.vue` 消费 `answer` 增量帧与 AG-UI `TEXT_MESSAGE_CONTENT` 增量，在气泡内逐段追加正文（打字机效果），收到 `result` / `RUN_FINISHED` 后对齐最终文本并一次性落地置信度、证据、澄清、降级等元信息，自动收起思考过程。
- 前端流式出口对齐 Python 后端网关：`vite.config.ts` 开发代理 `/api` 指向 `9080`（并支持 `VITE_GATEWAY_URL` 覆盖），消除遗留 `8080` 指向；`ChatPanel.vue` 的 AG-UI 开关默认走 Python 网关下的 `/api/runtime/agui`。
- 断流、超时、降级与中断恢复语义保持不变：已显示增量不回滚，未收到结果时给出可读错误与追踪号，不自动重放可能已执行的写操作。

## Capabilities

### New Capabilities

- `chat-answer-streaming`: 后端向前端逐段推送助手回复正文增量，Vue 对话页逐段流式渲染并在最终帧对齐权威结果与元信息，保持保密边界与断流可恢复性。

### Modified Capabilities

无（不改动既有 capability 的 requirement；新增能力与 `chat-thinking-progress`、`agui-runtime-streaming`、`chat-response-traceability`、`web-request-timeout` 并存兼容）。

## Impact

- 前端：`echannel-agent-web/src/components/ChatPanel.vue`、`src/api/client.ts`、`src/api/agui.ts`、`src/api/http.ts`、`src/types.ts`、`vite.config.ts`、`echannel-agent-web/README.md`。
- 后端：`pyagent/runtime/router.py`、`pyagent/runtime/chat.py`、`pyagent/runtime/agent.py`、`pyagent/interop/agui.py`；测试 `tests/test_runtime.py`、`tests/test_interop.py`。
- API：`/api/v1/chat/stream` 增加可选 `answer` SSE 帧（非破坏性，旧客户端忽略即可）；`/agui` 的 `TEXT_MESSAGE_CONTENT` 由单帧变多帧，`RUN_FINISHED` 与 `outcome` 契约不变。
- 不在本次范围：改造 `model_gateway.py` 为模型原生 token streaming（如 LangChain `.stream()` / Ollama `stream=True`）。增量分块由后端在现有生成结果之上按块发出，后续可无缝替换为真实 token 增量。
