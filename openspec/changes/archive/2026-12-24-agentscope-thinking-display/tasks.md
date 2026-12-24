# Tasks

## 1. 共享对话编排与幂等基础

- [x] 1.1 抽取共享编排组件（会话恢复、`ToolContext`/`DialogueExchange`/`AgentRequest` 构造、会话与 `ConversationHistoryStore` 写入、`ChatResponse` 组装），`ChatController.chat()` 改为调用它，并加入 `(userId, sessionId, taskId)` 幂等结果复用；验证：`mvn -o -pl echannel-agent-app -am test` 全绿，`ChatControllerTest` 既有断言不改即通过
- [x] 1.2 补幂等与历史一致性单测（同一 `X-Task-Id` 重试不重复调用运行时、历史仅追加一轮、`X-Task-Id` 缺省时不启用幂等）；验证：`mvn -o -pl echannel-agent-app -am test` 全绿且新用例出现在 surefire 报告中

## 2. 运行时事件流与阶段映射

- [x] 2.1 `AgentScopeDialogueRuntime` 增加流式入口，用 `ReActAgent.streamEvents(...)` 替代 `.block()` 独占路径，按 `design.md` D2 把 AgentScope 事件映射为带 `seq`、`phase`、`summary`、`elapsedMs` 的 `ThinkingEvent`；验证：新增 `AgentScopeDialogueRuntimeTest` 用例覆盖理解/规划/执行/观察/整理五阶段及耗时单调递增。注：2.0.5 的 `streamEvents` 不接受 `StreamOptions`（该项仅属旧 `stream(...)` API），关闭 reasoning chunk 增量改由 `ThinkingRecorder` 事件白名单实现，不消费 `*DeltaEvent` 与工具入参
- [x] 2.2 阶段摘要复用 `steps(...)` 收敛（≤20 汉字、最多 5 条、仅中文动作名、无内部工具标识与入参原文），保证流式阶段序列与最终 `AgentReply.steps()` 同源；验证：单测断言摘要不含 `rdmp_*`、`allowedTools`、异常类名与原始用户输入，且与同步结果 `steps` 一致

## 3. SSE 接口与网关透传

- [x] 3.1 新增 `POST /api/v1/chat/stream`（`SseEmitter`：`thinking` / `result` / `error` 帧、15 秒心跳、超时 = `agent.dialogue.timeout-seconds + 30s`、响应头 `Cache-Control: no-cache` 与 `X-Accel-Buffering: no`），复用共享编排与四条文案出口；验证：新增 `ChatStreamControllerTest` 覆盖普通问答、工具执行、澄清、未授权、降级五类场景，`result` 与 `/chat` 同构
- [x] 3.2 验证后端网关对 `/api/agent/**` SSE 的长连接透传与限流计数不变；验证：`scripts/demo-up.ps1` 起三进程后 `curl -N` 经 `:8080/api/agent/api/v1/chat/stream` 能在结果返回前分段收到 `thinking` 帧，Agent 路由限流测试 `RateLimitFilterTest` 全绿

## 4. 前端流式展示与折叠交互

- [x] 4.1 `api/http.ts` 增加 `httpStream()`（复用 `gatewayUrl()`、`X-Trace-Id`/`X-User-Id`、超时与 `ApiError`，解析 SSE 帧），`api/client.ts` 增加 `chatStream()` 与可取消句柄；验证：`npm run typecheck` 零告警
- [x] 4.2 `types.ts` 增加 `ThinkingStep` / `ChatStreamEvent`，`ChatPanel.vue` 增加「思考过程」折叠区：发送后展开并逐条追加、收到 `result` 自动收起并展示最终正文、已收起可手动展开回看、历史回填默认收起、原 `<ol class="steps">` 并入折叠区，加载文案随最新阶段更新；验证：`npm run typecheck && npm run build` 通过
- [x] 4.3 实现回退与防重复：仅在未收到任何 `thinking` 帧的连接失败时自动回退 `api.chat()`；已收到阶段帧后中断则展示可读错误与 `traceId` 并沿用同一 `X-Task-Id` 由用户手动重试，命中服务端幂等不产生二次写入；验证：前端手工断网/中断演练不出现两条助手回复，后端幂等单测全绿

## 5. 收口验证

- [x] 5.1 全量回归：`mvn -o clean test`（37 类 / 185 tests / 0 failures / 0 errors）、`scripts/e2e-smoke.ps1`（7 段全通过）、`scripts/smoke-rdmp.sh`（PASS=19 FAIL=0）全通过，既有 35 类单测用例无删减
- [x] 5.2 在 `README.md` 接口表补 `POST /api/v1/chat/stream` 及「思考过程」展示说明，并在 `openspec/changes/slim-code-30/manual-checklist.md` 的路径之外补「思考过程展开→自动收起→手动回看→中断回退」手工路径，浏览器实走通过（7.1 主路径 / 7.2 回退 / 7.3 中断与同 `X-Task-Id` 重试均通过）
- [x] 5.3 规格校验：`openspec validate agentscope-thinking-display --strict` 通过

## Workflow follow-up

- 评审通过后执行 `openspec archive agentscope-thinking-display`，确认新增 `chat-thinking-progress` 与 `chat-response-traceability` 增量正确合入 `openspec/specs/`。
