# Tasks

## 1. 前端会话进入逻辑改造

- [x] 1.1 在 `echannel-agent-web/src/components/ChatPanel.vue` 删除 `STORAGE_KEY`、`readStoredSession()`、`persistSession()` 及 4 处 `persistSession()` 调用，保留 `newTrace()` 与 `items = ref([])` 的初始空状态
- [x] 1.2 将 `onMounted` 简化为仅调用 `refreshHistory()`，不再从 `localStorage` 读回并调用 `openConversation(stored)`，验证 `npm run typecheck` 通过（无未使用变量/函数报错）

## 2. 历史切换能力回归确认

- [x] 2.1 核对 `openConversation(id)`、`newConversation()`、`renameConversation`、`deleteConversation` 与历史侧栏 `ConversationSidebar.vue` 未被破坏，验证手动点击历史项仍可加载旧会话消息并续问
- [x] 2.2 运行 `npm run build`（`vue-tsc --noEmit && vite build`）构建通过，无类型或编译错误

## 3. 交互行为验证

- [x] 3.1 手工验证：打开助手为空状态 → 提问产生消息 → 关闭抽屉 → 再次打开为空状态且 `sessionId` 与上次不同，新提问写入新会话（服务端会话列表新增一条）
- [x] 3.2 手工验证：在会话中刷新页面后点击打开助手，为空状态且未自动恢复刷新前会话；随后点开「历史」选中旧会话，消息正确还原且续问追加到该会话

## 4. 规格同步与收尾

- [x] 4.1 运行 `openspec validate "new-session-per-assistant-entry" --strict` 通过，确认 `chat-conversation-history` 的 REMOVED/ADDED 在归档时可正确合并

## Workflow follow-up

- 评审通过、构建与交互验证完成后归档：`openspec archive "new-session-per-assistant-entry"`。
- 归档后核对 `openspec/specs/chat-conversation-history/spec.md` 中已无「刷新后保持当前会话」，并含「每次进入助手新建会话」。
