<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api/client'
import type { MemoryChange, UserProfileMemorySnapshot } from '../types'

/**
 * 助手消息附近的长期记忆变更轻量卡片。
 * 仅展示后端返回的变更摘要；删除当前条目复用画像 DELETE 接口，不依赖 RDMP 写授权。
 */
const props = defineProps<{
  changes: MemoryChange[]
}>()

const emit = defineEmits<{
  (e: 'deleted', snapshot: UserProfileMemorySnapshot): void
}>()

const removingField = ref<string | null>(null)
const deletedKeys = ref(new Set<string>())

const ACTION_TEXT: Record<MemoryChange['action'], string> = {
  SAVED: '已记住',
  UPDATED: '已更新',
  DELETED: '已删除',
  CLEARED: '已清空'
}

function changeKey(change: MemoryChange, index: number): string {
  return `${change.action}-${change.field ?? change.label}-${index}`
}

function displayAction(change: MemoryChange, key: string): MemoryChange['action'] {
  return deletedKeys.value.has(key) ? 'DELETED' : change.action
}

function actionText(action: MemoryChange['action']): string {
  return ACTION_TEXT[action] ?? '记忆已变更'
}

function canRemove(change: MemoryChange, key: string): boolean {
  return !deletedKeys.value.has(key)
    && (change.action === 'SAVED' || change.action === 'UPDATED')
    && !!change.field && change.field.trim().length > 0
}

async function removeChange(change: MemoryChange, key: string): Promise<void> {
  const field = change.field?.trim()
  if (!field || removingField.value) {
    return
  }
  try {
    await ElMessageBox.confirm(
      `确定删除「${change.label}」这条长期记忆吗？`,
      '删除长期记忆',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  removingField.value = field
  try {
    const snapshot = await api.deleteProfileMemoryField(field)
    deletedKeys.value = new Set([...deletedKeys.value, key])
    ElMessage.success('已删除该条记忆')
    emit('deleted', snapshot)
  } catch {
    // 不向用户暴露 traceId、内部类名或 HTTP 细节
    ElMessage.error('删除失败，请稍后重试')
  } finally {
    removingField.value = null
  }
}
</script>

<template>
  <div v-if="changes.length" class="memory-changes" aria-label="长期记忆变更">
    <div
      v-for="(change, index) in changes"
      :key="changeKey(change, index)"
      class="memory-change"
      :class="`memory-change--${displayAction(change, changeKey(change, index)).toLowerCase()}`"
    >
      <span class="memory-change__dot" aria-hidden="true" />
      <div class="memory-change__content">
        <div class="memory-change__line">
          <span class="memory-change__action">{{ actionText(displayAction(change, changeKey(change, index))) }}</span>
          <span class="memory-change__label">{{ change.label }}</span>
          <span
            v-if="displayAction(change, changeKey(change, index)) !== 'DELETED'
              && (change.action === 'SAVED' || change.action === 'UPDATED')
              && change.newValue"
            class="memory-change__value"
          >{{ change.newValue }}</span>
        </div>
      </div>
      <el-button
        v-if="canRemove(change, changeKey(change, index))"
        class="memory-change__delete"
        link
        type="danger"
        size="small"
        :loading="removingField === change.field"
        :disabled="removingField !== null"
        @click="removeChange(change, changeKey(change, index))"
      >
        删除
      </el-button>
    </div>
  </div>
</template>

<style scoped>
.memory-changes {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 8px;
}

.memory-change {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 7px 10px;
  border: 1px solid var(--c-line, var(--line));
  border-left: 3px solid var(--c-accent, var(--primary));
  border-radius: 8px;
  background: var(--c-accent-soft, var(--primary-soft));
  font-size: 12px;
  line-height: 1.5;
  min-width: 0;
}

.memory-change--deleted,
.memory-change--cleared {
  border-left-color: var(--c-amber, var(--warn));
  background: var(--warn-soft);
}

.memory-change__dot {
  width: 6px;
  height: 6px;
  margin-top: 6px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.55;
  flex: 0 0 auto;
}

.memory-change__content {
  flex: 1;
  min-width: 0;
}

.memory-change__line {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
}

.memory-change__action {
  font-weight: 600;
  color: var(--c-ink, inherit);
  flex: 0 0 auto;
}

.memory-change__label {
  color: var(--c-ink-2, inherit);
  font-weight: 600;
  flex: 0 0 auto;
}

.memory-change__value {
  color: var(--c-ink-3, var(--muted));
  word-break: break-word;
  min-width: 0;
}

.memory-change__delete {
  flex: 0 0 auto;
  height: auto;
  padding: 0;
}
</style>
