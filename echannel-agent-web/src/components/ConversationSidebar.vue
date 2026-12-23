<script setup lang="ts">
import { ref } from 'vue'
import type { ConversationSummary } from '../types'

const props = defineProps<{
  items: ConversationSummary[]
  activeId: string
  available: boolean
  open: boolean
}>()

const emit = defineEmits<{
  select: [sessionId: string]
  create: []
  rename: [sessionId: string, title: string]
  remove: [sessionId: string]
}>()

const editingId = ref('')
const draft = ref('')

function relative(ts: number): string {
  const diff = Date.now() - ts
  const minutes = Math.floor(diff / 60_000)
  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时前`
  const days = Math.floor(hours / 24)
  if (days < 7) return `${days} 天前`
  return new Date(ts).toLocaleDateString('zh-CN')
}

function startRename(item: ConversationSummary) {
  editingId.value = item.sessionId
  draft.value = item.title
}

function cancelRename() {
  editingId.value = ''
  draft.value = ''
}

function commitRename(item: ConversationSummary) {
  const title = draft.value.trim()
  if (!title) {
    window.alert('标题不能为空')
    return
  }
  if ([...title].length > 50) {
    window.alert('标题最多 50 个字')
    return
  }
  emit('rename', item.sessionId, title)
  cancelRename()
}

function remove(item: ConversationSummary) {
  if (window.confirm(`删除「${item.title || '未命名会话'}」后不可恢复，确认删除？`)) {
    emit('remove', item.sessionId)
  }
}
</script>

<template>
  <aside class="history" :class="{ 'history--open': props.open }">
    <div class="history__head">
      <span>历史对话</span>
      <button class="history__new" type="button" @click="emit('create')">新建</button>
    </div>

    <p v-if="!props.available" class="history__notice">历史对话暂时无法加载，你仍可以继续新对话。</p>
    <p v-else-if="props.items.length === 0" class="history__empty">暂无历史对话</p>

    <ul v-else class="history__list">
      <li
        v-for="item in props.items"
        :key="item.sessionId"
        class="history__item"
        :class="{ 'history__item--active': item.sessionId === props.activeId }"
        @click="emit('select', item.sessionId)"
      >
        <div v-if="editingId !== item.sessionId" class="history__title">{{ item.title || '未命名会话' }}</div>
        <div v-else class="history__edit" @click.stop>
          <input v-model="draft" maxlength="50" @keydown.enter="commitRename(item)" @keydown.esc="cancelRename" />
          <button type="button" @click="commitRename(item)">保存</button>
        </div>

        <div class="history__meta">
          <span>{{ relative(item.updatedAt) }}</span>
          <span>{{ item.turnCount }} 轮</span>
        </div>
        <div v-if="item.lastSnippet" class="history__snippet">{{ item.lastSnippet }}</div>

        <div class="history__actions">
          <button type="button" @click.stop="startRename(item)">重命名</button>
          <button type="button" @click.stop="remove(item)">删除</button>
        </div>
      </li>
    </ul>
  </aside>
</template>

<style scoped>
.history {
  display: none;
  width: 220px;
  min-width: 220px;
  border-right: 1px solid var(--line);
  padding: 12px 10px;
  overflow: auto;
  background: #fbfcfe;
}

.history--open {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.history__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--muted);
  padding: 0 4px;
}

.history__head span {
  font-size: 13px;
  color: inherit;
}

.history__new {
  background: transparent;
  border: 1px solid var(--line);
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 12px;
  color: var(--muted);
  cursor: pointer;
}

.history__notice,
.history__empty {
  margin: 4px 4px 0;
  font-size: 12px;
  color: var(--muted);
  line-height: 1.6;
}

.history__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.history__item {
  border: 1px solid transparent;
  border-radius: 8px;
  padding: 7px 8px;
  cursor: pointer;
  transition: background 0.15s, border-color 0.15s;
}

.history__item:hover {
  background: #f3f6fb;
}

.history__item--active {
  background: var(--primary-soft);
  border-color: transparent;
}

.history__title {
  font-size: 13px;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.history__meta {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--muted);
  margin-top: 2px;
}

.history__snippet {
  font-size: 11px;
  color: var(--muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  margin-top: 2px;
}

.history__actions {
  display: none;
  gap: 8px;
  margin-top: 4px;
  font-size: 11px;
}

.history__item:hover .history__actions {
  display: flex;
}

.history__actions button {
  background: transparent;
  border: none;
  padding: 0;
  color: var(--primary);
  cursor: pointer;
  font-size: 11px;
}

.history__actions button:last-child {
  color: var(--danger);
}

.history__edit {
  display: flex;
  gap: 6px;
}

.history__edit input {
  flex: 1;
  min-width: 0;
  border: 1px solid var(--line);
  border-radius: 6px;
  padding: 2px 6px;
  font: inherit;
  font-size: 12px;
}

.history__edit button {
  border: 1px solid var(--line);
  border-radius: 6px;
  background: #fff;
  font-size: 11px;
  padding: 2px 6px;
  cursor: pointer;
}

@media (max-width: 1100px) {
  .history--open {
    position: absolute;
    top: 0;
    bottom: 0;
    left: 0;
    z-index: 6;
    background: #fff;
    box-shadow: 4px 0 14px rgba(15, 35, 70, 0.12);
  }
}
</style>
