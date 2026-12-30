# Tasks

## 1. 流帧归一化与纯函数单测

- [x] 1.1 新增 `echannel-agent-web/src/api/streamFrames.ts`，定义统一 `StreamEffect` 与 `normalizeChatStreamFrame`，覆盖默认 SSE 的 `thinking`（`seq`/`phase`/`summary`/`elapsedMs`）、`result`（`ChatResponse`）与 `error`（`{message,traceId}`）帧，未知帧返回空效果；补充 `node --test` 单测覆盖三类帧与心跳注释忽略；验证：`node --test` 全绿且 `npm run typecheck` 通过
- [x] 1.2 在同一模块实现 `normalizeAguiFrame`，覆盖 `RUN_STARTED`、`REASONING_MESSAGE_START/CONTENT/END`、`CUSTOM`（`name=phase` 携带 `phase`/`seq`）、`TOOL_CALL_START/END`、`TEXT_MESSAGE_START/CONTENT/END`、`RUN_FINISHED`（含 `outcome.interrupts`）、`RUN_ERROR`，未知/扩展帧返回空效果；补充单测覆盖文本增量顺序、生命周期帧不生成正文、未知帧忽略；验证：`node --test` 全绿
- [x] 1.3 提供 AG-UI 阶段累积还原 helper：把 `REASONING_MESSAGE_CONTENT` 与随后 `CUSTOM(phase,seq)` 配对为同一条 `ThinkingStep`，缺 `CUSTOM` 时保留摘要并回退 `phase=ANSWER`，保证不重复追加阶段；补充单测覆盖配对、缺帧、乱序与多轮场景；验证：`node --test` 全绿

## 2. API 层与 Vue 对话页接入

- [x] 2.1 `echannel-agent-web/src/api/client.ts` 与 `api/agui.ts` 接入归一化层，不再过滤掉后端已推送的有效帧；保留 `api/http.ts` 的 `httpStream` 分帧、心跳注释忽略、trace/user/task 头注入与超时语义；验证：`npm run typecheck` 通过且帧回放单测证明两类入口无有效帧丢弃
- [x] 2.2 `ChatPanel.vue` 默认 SSE 分支按 `StreamEffect` 逐帧追加阶段并展示 `seq`、`phase`、中文摘要与 `elapsedMs`，加载态同步显示最新摘要；`result` 帧补齐正文与 `meta` 后自动收起思考区，`error` 帧沿用既有错误气泡；验证：模板与帧回放单测/浏览器回放确认心跳不产生阶段条目、正文不混入阶段摘要
- [x] 2.3 `ChatPanel.vue` AG-UI 分支按 `StreamEffect` 消费全部帧：`TEXT_MESSAGE_CONTENT` 增量按序追加到当前助手气泡、`CUSTOM`/`TOOL_CALL_*` 更新阶段与加载态、`RUN_FINISHED` 仅补齐 `meta` 与 `interrupt` 而不覆盖已展示正文、`RUN_ERROR` 展示可读错误；验证：`npm run typecheck` 与 `npm run build` 通过，帧回放单测确认无重复正文与空白思考条目
- [x] 2.4 保持断流回退、幂等与单气泡语义：未收到任何阶段/运行事件才自动回退同步 `/api/v1/chat`，已收到事件后中断展示可读错误与 `traceId` 且沿用同一 `taskId` 手动重试；`resumeInterrupt` 沿用同一 `threadId` 与 `resume[]` 并清空后重渲；验证：两种中断路径各生成唯一一条助手气泡，不重复发起写操作

## 3. 集成验证与文档同步

- [x] 3.1 以 `local` profile 启动单体并运行前端 dev，分别在 `VITE_AGUI_ENABLED` 未设置与 `true` 两种模式下实测一轮对话：阶段逐帧可见、加载态跟随最新阶段、正文不重复、结束自动收起、历史回填默认收起；验证：浏览器控制台 0 error，网络面板可见 SSE 帧逐条到达，未知/心跳帧不污染正文
- [x] 3.2 运行前端 `node --test`、`npm run typecheck`、`npm run build` 与后端 `mvn -q test`；验证：全部命令 exit 0，无类型、构建或后端测试回归
- [x] 3.3 同步 `README.md` 中前端流式展示与 `VITE_AGUI_ENABLED` 说明，核对 `openspec/specs/chat-thinking-progress` 与 `agui-runtime-streaming` 的 MODIFIED 增量口径；验证：`openspec validate frontend-vue-stream-output --strict` 通过且文档描述与现行前端行为一致
