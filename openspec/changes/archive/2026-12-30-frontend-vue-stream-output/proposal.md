# Proposal

## Why

现有 Vue 对话页（`ChatPanel.vue`）虽然已接入后端两条 SSE 流，但消费不完整：默认 SSE 模式只在折叠区追加阶段摘要、正文必须等 `result` 帧才出现且未展示阶段/耗时；AG-UI 模式忽略了后端已推送的 `RUN_STARTED`、`CUSTOM`、`TOOL_CALL_*`、`REASONING_MESSAGE_START/END`、`TEXT_MESSAGE_START/END` 等帧，流式信息没有真正逐帧呈现给用户。用户要求检查现有前端 Vue 页面并让后端返回的流信息以流式输出展示。

## What Changes

- 梳理并统一前端流消费口径：在 `echannel-agent-web/src/api/` 建立可复用的流帧解析/归一化层，覆盖默认 SSE（`thinking`/`result`/`error` 与心跳注释）与 AG-UI（`RUN_*`、`REASONING_MESSAGE_*`、`CUSTOM`、`TOOL_CALL_*`、`TEXT_MESSAGE_*`）两条后端流，不改动后端 SSE 契约。
- 改造 `ChatPanel.vue`：按帧实时渲染阶段序号、阶段标识、中文摘要与耗时，加载态显示当前阶段；正文按 `TEXT_MESSAGE_CONTENT` 增量逐帧输出（保留最终结果帧对元信息、置信度、澄清、降级与证据的补齐），避免正文只在结束时一次性出现。
- 保留并强化既有边界：思考过程进行中展开、结束自动收起、历史回填默认收起；未知/扩展事件不拼入正文；建连失败自动回退同步接口、中途断流展示可读错误与 traceId 并沿用同一任务标识重试，不产生第二条助手气泡或二次写入；会话/线程/追踪/授权头与 429 提示口径不变。
- 补充前端流帧解析与页面渲染的自动化验证，并明确两种模式（`VITE_AGUI_ENABLED` 默认关闭、可选开启）均完整消费各自流信息。

**假设（非 BREAKING）**：本变更只改前端 Vue 消费与展示，不修改后端 `/api/v1/chat/stream` 与 `/api/runtime/agui` 的帧格式、默认值与开关；`VITE_AGUI_ENABLED` 仍默认关闭。

## Capabilities

### New Capabilities

（无。前端流式渲染行为已由既有能力覆盖，复用其精确路径，不新建近似能力。）

### Modified Capabilities

- `chat-thinking-progress`: 前端对 `/api/v1/chat/stream` 的阶段帧须实时展示阶段、顺序、中文摘要与耗时并逐帧更新加载态；最终结果帧保持既有字段与自动收起/历史回填语义。
- `agui-runtime-streaming`: 前端须按语义消费后端实际推送的全部 AG-UI 帧（运行开始、思考起止与内容、阶段 `CUSTOM`、工具调用起止、文本起止与增量、运行结束与错误），文本增量逐帧渲染且未知事件不拼入正文。

## Impact

- 代码：`echannel-agent-web/src/api/http.ts`（SSE 分帧与心跳/超时）、`api/client.ts`、`api/agui.ts`、`types.ts`、`components/ChatPanel.vue`；必要时新增前端流帧解析辅助模块与对应单元测试。
- 后端：无改动；`/api/agent/api/v1/chat/stream`、`/api/runtime/agui`、`POST /api/v1/chat` 契约、限流与幂等语义保持不变。
- 配置与文档：`echannel-agent-web/.env.development` 不需要改开关；按需同步 `README.md` 中前端流式展示说明与 `openspec/specs/` 对应规格的 MODIFIED 增量。
- 验证：前端 `npm run typecheck` / `npm run build`、流帧解析单测、浏览器或 Playwright 实测默认 SSE 与 AG-UI 两种模式的逐帧展示、中断回退与自动收起。
