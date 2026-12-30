# Tasks

> 依据 `specs/chat-answer-streaming/spec.md` 与 `design.md` 实施。保持既有 SSE `thinking`/`result`/`error`、AG-UI `outcome`、同步 `/api/v1/chat` 与幂等语义不变。

## 1. 后端正文增量帧

- [x] 1.1 新增共用正文切块器（优先按中文标点/换行切分，块长上限 24 字符、≥6 字符后沿边界收尾，空文本不发帧，按序拼接等于原文），位于 `pyagent/runtime/` 内由对话路由与 AG-UI 共享；验证：单测覆盖多句、标点边界、超长无标点与空文本，拼接结果与原文逐字一致
- [x] 1.2 在 `pyagent/runtime/chat.py::handle_turn` / `_run_turn` 增加可选 `on_answer` 回调（单一收口点位于 `filter_user_text` 之后，解构合并已完成；`agent.py` 无需改动），同步入口不传回调时行为不变；验证：单测确认增量文本不含内部工具名/提示词/敏感原文，且拼接等于 `result.text`
- [x] 1.3 `pyagent/runtime/router.py::/api/v1/chat/stream` 通过 `loop.call_soon_threadsafe` 将 `answer` 增量帧入队（`event: answer`，紧凑 JSON `{"delta":"..."}`），保证全部先于 `result` 帧，保留 15s 心跳与 `X-Accel-Buffering: no`；验证：流式集成测试按序收到多个 `answer` 帧与唯一 `result` 帧，帧拼接与 `result.text` 一致，`result` 字段与同步接口同构

## 2. AG-UI 多帧文本增量

- [x] 2.1 `pyagent/interop/agui.py::_reply_frames` 使用同一 `messageId` 按块发出多个 `TEXT_MESSAGE_CONTENT` 帧，随后 `TEXT_MESSAGE_END` 与 `RUN_FINISHED`；`outcome.interrupts[].prompt` 与 `resume` 契约不变；验证：`tests/test_interop.py` 增加多帧断言，确认 delta 拼接等于回复正文、中断与恢复语义不变
- [x] 2.2 为 `tests/test_runtime.py`、`tests/test_interop.py` 补齐保密与兼容断言：未知帧不进入正文、敏感输入不出现在增量帧、旧客户端仅按 `result` 帧消费仍完整；验证：`pytest tests/test_runtime.py tests/test_interop.py` 全部通过

## 3. Vue 前端流式渲染

- [x] 3.1 `echannel-agent-web/src/types.ts` 与 `src/api/client.ts` 增加 `answer` 帧类型并在 `chatStream` 中透传；验证：`npm run typecheck` 通过，未识别帧被忽略
- [x] 3.2 `echannel-agent-web/src/components/ChatPanel.vue` 消费 `answer` 增量逐段追加到当前助手气泡并展示流式光标；`result` 到达时以 `data.text` 权威覆盖、落地 `meta` 并自动收起思考过程；`applyError` 保留已渲染正文并以 `errorMessage` 单独展示；零帧回退判定扩展为 `gotAnyFrame`（thinking/answer 任一）；验证：`npm run typecheck && npm run build` 通过，浏览器下可见正文逐段输出、元信息最终落地、断流不清空已显示文本
- [x] 3.3 `ChatPanel.vue::runAguiTurn` 与 `resumeInterrupt` 同步流式态与错误保留（同一 `messageId` 多帧 delta 已累加，`RUN_FINISHED`/`RUN_ERROR` 清除流式态），`VITE_AGUI_ENABLED` 默认值保持 `false`；验证：开启 `VITE_AGUI_ENABLED=true` 时正文逐段出现，中断批准/驳回后仍仅一条助手回复
- [x] 3.4 `echannel-agent-web/vite.config.ts` 将开发代理 `/api` 指向 `http://localhost:9080`（Python 网关），同步更新 `echannel-agent-web/README.md` 的端口与流式说明；验证：`npm run dev` 下 `/api/agent/api/v1/chat/stream` 与 `/api/runtime/agui` 成功转发到 Python 网关

## 4. 集成验收

- [x] 4.1 以 `MODEL_PROVIDER=mock` 启动 Python 网关，端到端验证 Vue 对话页：阶段进展 → 正文增量 → 元信息落地 → 思考过程收起，且与同步 `/api/v1/chat` 正文一致；验证：既有 `--requires api,mock` 验收（55 条）`FAIL=0 && ERROR=0`
- [x] 4.2 验证断流与写授权中断场景：中途断流保留增量并给出可读错误与追踪号、不自动回退同步；写操作中断后沿用同一 `threadId`/`X-Task-Id` 恢复且不重复写入；验证：后端幂等断言与前端手动重试均通过，仅一条助手回复

## Workflow follow-up

- 实施完成后按项目规范更新 `reports/` 验收记录，并在评审通过后归档本变更。
