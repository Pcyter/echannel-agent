# Design

## Context

现状（`echannel-agent-web/src/components/ChatPanel.vue`，约 1300 行）：

- 生成中输入区从上到下堆叠：独立队列面板（`chat__queue`，含"清空队列/移除"）→ 长占位符 textarea → 写授权复选框 → 四个按钮（停止 / 停止并重发 / 插话 / 追加任务）。
- 排队消息已以 `kind: 'queued'` 的用户气泡呈现在消息列表（`enqueueFollowUp`），但操作入口独立在队列面板里，两处重复展示同一数据。
- 插话走 `api.interject(sessionId, taskId, text)`，停止走 `api.cancelTurn`，两者均为既有服务端契约；排队项本体 `queuedFollowUps: Array<{text, item}>` 是纯前端数组。
- AG-UI 通道（`VITE_AGUI_ENABLED=true`）下插话/停止不支持，现状是 alert 提示。

## Goals / Non-Goals

**Goals:**
- 生成中提交一律排队（现状 `send()` 已如此，需把专用按钮路径合并进来），气泡即队列的唯一呈现与操作面。
- 排队气泡提供插话/修改/删除三个操作（悬停显示，风格对齐参考图的极简图标操作）。
- 主按钮二态化：空闲「发送」/ 运行中「停止」，移除其余三个按钮与队列面板。

**Non-Goals:**
- 不改后端接口，不做已完成/历史消息的修改与删除（见 proposal 决策记录）。
- 不改插话合并、停止取消、队列自动发送的服务端行为与事件契约。
- 不动 `ConversationSidebar`、`AssistantDock` 抽屉布局逻辑。

## Decisions

1. **队列呈现在输入框上方的任务列表（2027-01-01 用户反馈两轮修订）**。排队消息不再以用户气泡混入消息流，而是渲染在输入框正上方（`chat__input` footer 顶部、textarea 之前）的任务队列区（`chat__tasks`）：每条排队消息为一个紧凑消息条（原文 + 行尾常显操作按钮），头部带队列计数与"本轮结束后按顺序自动发送"提示。第一版 sticky 在消息列表顶部会遮挡向上滚动的对话内容，第三轮移到输入框上方并去掉 sticky，实测与消息列表零重叠。数据模型不变（`items` 中 `kind==='queued'` 的项），仅渲染分流：`flowItems`（非排队）走既有消息流，`taskItems`（排队）走任务队列区；自动发送时 `runNextQueuedFollowUp` 把 `kind` 置空，条目即回归消息流成为普通用户气泡。
   - 备选：气泡内联呈现（第一版实现）；消息列表顶部 sticky 任务区（第二轮）。均放弃——前者不醒目，后者遮挡对话。

2. **操作按钮常显在条目行尾（修订）**。参考图的极简模式是消息条右端固定一排小图标按钮；第一版的"悬停显示"在触屏和实际使用中发现不明显，改为常显（`.op` 按钮直接渲染在任务条目行尾），不做悬停显隐。插话/修改/删除复用第一版已验证的处理函数（`interjectQueued` / `startEditQueued` / `removeQueued`）。

3. **主按钮固定右缘（修订）**。`chat__actions` 从 `space-between`（左侧队列 chip + 右侧按钮）改为按钮独占右缘（`justify-content: flex-end`），队列计数移入任务队列区头部；运行状态切换（发送↔停止）与队列增减时按钮位置不再左右移动。第一版 chip 消失时按钮跳到左侧的问题由此消除。

4. **主按钮二态：单按钮 + `loading` 切换**。模板上 `v-if="loading"` 显示「停止」（调用 `stopTurn`），`v-else` 显示「发送」（`send`）。删除 `stopAndRestart`、`interjectFromInput`、`enqueueFromInput` 的按钮入口；`stopAndRestart` 整体删除（其"取消 + 用输入框内容重发"路径由已停止消息的"编辑后重发 + 发送"两步覆盖，语义等价且幂等控制不变）。`enqueueFromInput` 的逻辑保留为 `send()` 在 `loading` 分支的内部路径（现状已是如此），仅删按钮。
   - 备选：保留 `stopAndRestart` 函数挂到已停止消息上。放弃——已停止气泡已有 `resendCancelled`/`editCancelled`，功能重复。

5. **AG-UI 通道的插话操作降级**。`aguiEnabled` 时任务条目的插话按钮置灰（`disabled` + `title` 提示），点击不 alert；停止主按钮同样置灰 + `title`（现状是点击后 alert，改为不可用态更直观，提示文案不变）。

6. **文案与布局收敛**。占位符缩短为「输入消息，Enter 发送，Shift+Enter 换行」；生成中占位符改为「生成中，直接发送将加入队列」；提示行"Enter 追加任务…"删除（占位符已表达）；写授权复选框保留原位置，label 收紧为「写授权：」前缀。

## Risks / Trade-offs

- [排队气泡"直接移除"与历史可核对性冲突] → 删除仅发生在发送前，消息从未进入服务端会话/历史，无审计缺口；任务气泡移除时同步清 `queuedFollowUps`，防止"气泡没了但仍会发送"。
- [`stopAndRestart` 删除被存量用户依赖] → 停止后输入框内容保留 + 已停止气泡"编辑后重发"覆盖同一意图；在 tasks 中安排一次手动回归验证该路径。
- [修改编辑期间本轮收口触发自动发送] → 自动发送（`runNextQueuedFollowUp`）只取队首未编辑项之前检查 `loading`；"编辑中"项在确认前从 `runNextQueuedFollowUp` 的候选中跳过，编辑确认后恢复，避免发出半编辑文本。
- [插话提交失败后消息去留] → `interjectTurn` 现有失败路径会把气泡标为"未并入"并保留原文；提升失败时把该项按原文本放回队列原位置，用户可重试或删除。
