# Design

## Context

见 proposal.md。已确认的代码事实：

- `AssistantDock.vue:70` 使用 `<ChatPanel v-if="open" @close="open = false" />`：关闭抽屉即卸载 `ChatPanel`，再次打开时组件重新初始化，`sessionId = ref(newTrace())`（`ChatPanel.vue:52`）。
- `ChatPanel.vue:405-413` 的 `onMounted` 会读取 `localStorage['echannel-agent.conversation']`，若非空则 `sessionId.value = stored` 并 `await openConversation(stored)`，把初始化好的新会话覆盖回旧会话。
- `persistSession()` 在 4 处调用：`openConversation`、 `newConversation`、两条发送路径（普通 chat 与 AG-UI）。其唯一消费方是 `readStoredSession()`。
- `openConversation(id)` 已实现完整的"手动切换到历史会话"（设置 `sessionId`、请求详情、映射消息、失败降级），并会刷新/收起历史侧栏；`newConversation()` 已实现"新建空会话"。
- 前端无测试框架，`package.json` 仅有 `build`（`vue-tsc --noEmit && vite build`）与 `typecheck`。

## Goals / Non-Goals

**Goals:**
- 每次打开 AI 助手抽屉都呈现空状态与全新的 `sessionId`，不自动恢复上次会话。
- 历史侧栏保持可用，用户主动点击历史项仍可切回旧会话并继续问答。

**Non-Goals:**
- 不改后端会话/历史接口与持久化逻辑。
- 不改历史列表、重命名、删除、脱敏等既有行为。
- 不改动 `AssistantDock.vue` 的 `v-if` 卸载策略（该策略已天然满足"打开即重新挂载"）。

## Decisions

### D1: 在 `ChatPanel.vue` 移除本地会话持久化与自动恢复

- 删除 `STORAGE_KEY`、`readStoredSession()`、`persistSession()` 及 4 处 `persistSession()` 调用。
- `onMounted` 简化为仅 `await refreshHistory()`，不再写 `sessionId.value`。
- **理由**：`localStorage` 的唯一用途就是跨卸载恢复上次会话；在"每次进入都新会话"口径下已无消费方，保留只会造成死代码与误导。
- **备选（弃）**：保留 `persistSession()` 仅在 `sessionStorage` 记住当前会话、但不自动恢复——无实际收益，增加维护成本。

### D2: 复用 `newTrace()` 与 `newConversation()` 语义

组件初始化时 `sessionId = ref(newTrace())` 已生成新标识；`items = ref([])` 已为空状态。`newConversation()` 继续承担"在当前抽屉内主动新建会话"按钮的职责（清除 `items`、关闭历史侧栏、生成新 `sessionId`）。两条路径共用同一套空状态与示例引导，无需新增入口逻辑。

### D3: 历史切换与"新会话"的边界

`openConversation(id)` 保持原样：用户主动点击历史项时才加载旧会话消息。此后若关闭抽屉再打开，组件重新挂载回到新会话；旧会话的历史数据仍存于服务端，随时可再次从历史列表打开。服务端并不区分"新会话"与"历史会话"，首轮消息自然形成一条新会话记录。

## Risks / Trade-offs

- [用户刷新页面后不再自动回到刚才的会话] → 这是本次需求的预期行为；历史侧栏保留，用户可一键切回。
- [关闭抽屉再打开时，当前会话在界面上的选中态丢失] → 历史数据不丢，可通过历史列表重新打开；符合"每次进入新会话"口径。
- [旧版本残留的 `localStorage` 键可能影响用户] → 移除读取逻辑后旧键被忽略，不产生行为影响；不做额外清理迁移，避免无谓副作用。
- [无前端自动化测试] → 以 `npm run build` 类型与构建检查 + 手工四步交互验证（打开→提问→关闭→再打开；打开→历史切换）兜底。

## Migration Plan

1. 修改 `ChatPanel.vue` 移除持久化与恢复逻辑。
2. 运行 `npm run build` 验证类型与构建通过。
3. 手工验证：① 首次打开为空状态；② 提问后关闭再打开为空状态且 `sessionId` 不同；③ 刷新页面后打开为空状态；④ 从历史列表点击旧会话可正常加载并续问。
4. 主规格同步：`openspec archive` 时把 `chat-conversation-history` 的 REMOVED/ADDED 合并进主 spec。
5. 回滚：git revert 对应提交；无后端/数据变更，回滚无残留。

## Open Questions

（无）
