# Proposal

## Why

当前 `ChatPanel.vue` 在 `onMounted` 时读取 `localStorage['echannel-agent.conversation']` 并自动 `openConversation(stored)`；由于 `AssistantDock.vue` 在关闭抽屉时以 `v-if` 卸载 `ChatPanel`，每次点击右下角 AI 助手按钮都会恢复上一次会话，而不是开启一段干净对话。这与"每次进入 AI 助手都新启动一个会话"的使用预期冲突，也让不同主题的咨询混在同一会话上下文中。

## What Changes

- **BREAKING（前端交互行为）**：每次打开 AI 助手抽屉时，前端生成全新的 `sessionId`，消息区为空状态，不自动加载或恢复上次会话；关闭抽屉再打开即为新会话，页面刷新后进入助手同样是新会话。
- 移除 `ChatPanel.vue` 对 `localStorage['echannel-agent.conversation']` 的自动恢复逻辑（不再在挂载时读回并打开旧会话）。
- 历史会话侧栏、历史列表、点击切换旧会话、重命名、删除均**保持不变**；用户仍可主动从「历史」中选择任意旧会话继续问答。
- 同步修改 `chat-conversation-history` 规格中「刷新后保持当前会话」条款，改为「每次进入助手新建会话」。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `chat-conversation-history`：原「刷新后保持当前会话」要求前端记住并自动恢复上次会话，改为每次打开助手抽屉时启动新会话；历史列表与手动切换旧会话能力不变。

## Impact

- **代码**：`echannel-agent-web/src/components/ChatPanel.vue`（`onMounted` 恢复逻辑、`STORAGE_KEY`/`readStoredSession`/`persistSession` 相关处理）；`AssistantDock.vue` 现有 `v-if` 卸载行为无需改动。
- **后端**：无改动。`/api/v1/chat`、会话列表/详情/重命名/删除接口契约与历史写入逻辑保持原样；每次新 `sessionId` 的首轮消息会自然在服务端形成一条新会话记录。
- **文档/规格**：`openspec/specs/chat-conversation-history/spec.md` 中「刷新后保持当前会话」条款须替换。
- **兼容性与风险**：用户刷新页面后不再自动回到刚才的会话，需通过「历史」手动切换；已进入旧会话时关闭抽屉再打开会丢失该会话在界面上的选中态（历史数据本身不丢）。无前端单测框架，验收靠 `npm run build`（`vue-tsc --noEmit && vite build`）+ 手工交互验证。
