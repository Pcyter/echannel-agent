<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api/client'
import type { UserProfileMemoryFact, UserProfileMemorySnapshot } from '../types'

/**
 * 我的长期记忆：当前用户跨会话保存的背景事实。
 * 仅通过画像 REST 接口读取/删除，不在浏览器本地存储任何画像内容。
 */
const emit = defineEmits<{
  (e: 'changed', snapshot: UserProfileMemorySnapshot): void
}>()

const snapshot = ref<UserProfileMemorySnapshot | null>(null)
const loading = ref(false)
const loadError = ref('')
const actionError = ref('')
const busyField = ref<string | null>(null)
const clearing = ref(false)

const facts = computed<UserProfileMemoryFact[]>(() => snapshot.value?.facts ?? [])
const enabled = computed(() => snapshot.value?.enabled !== false)
const anonymous = computed(() => snapshot.value?.anonymous === true)
const canManage = computed(() => !anonymous.value)
const busy = computed(() => busyField.value !== null || clearing.value)

const examples = [
  '记住我的职业是需求分析师',
  '你都记得我什么',
  '忘记我的职业'
]

function applySnapshot(next: UserProfileMemorySnapshot): void {
  snapshot.value = {
    ...next,
    facts: Array.isArray(next.facts) ? next.facts : []
  }
}

/** 删除/清空响应最新，使仍在途的旧 GET 失效，避免旧快照覆盖操作结果。 */
function commitMutation(next: UserProfileMemorySnapshot): void {
  refreshSeq += 1
  loading.value = false
  applySnapshot(next)
}

let refreshSeq = 0

async function refresh(): Promise<void> {
  const seq = ++refreshSeq
  loading.value = true
  loadError.value = ''
  try {
    const next = await api.getProfileMemory()
    if (seq === refreshSeq) {
      applySnapshot(next)
    }
  } catch {
    if (seq === refreshSeq) {
      loadError.value = '暂时无法加载长期记忆，请稍后重试。'
    }
  } finally {
    if (seq === refreshSeq) {
      loading.value = false
    }
  }
}

function formatUpdatedAt(value: string | null | undefined): string {
  if (!value) return ''
  const time = new Date(value)
  if (Number.isNaN(time.getTime())) return ''
  const diffMs = Date.now() - time.getTime()
  const minute = 60_000
  const hour = 60 * minute
  const day = 24 * hour
  if (diffMs >= 0 && diffMs < minute) return '刚刚更新'
  if (diffMs >= minute && diffMs < hour) return `${Math.floor(diffMs / minute)} 分钟前更新`
  if (diffMs >= hour && diffMs < day) return `${Math.floor(diffMs / hour)} 小时前更新`
  if (diffMs >= day && diffMs < 7 * day) return `${Math.floor(diffMs / day)} 天前更新`
  return `${time.toLocaleDateString('zh-CN')} 更新`
}

function fullTime(value: string): string {
  const time = new Date(value)
  return Number.isNaN(time.getTime()) ? '' : time.toLocaleString('zh-CN')
}

async function removeFact(fact: UserProfileMemoryFact): Promise<void> {
  const field = fact.field?.trim()
  if (!canManage.value || !field || busy.value) {
    return
  }
  try {
    await ElMessageBox.confirm(
      `确定删除「${fact.label}」这条长期记忆吗？删除后，后续对话不再使用它。`,
      '删除长期记忆',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  busyField.value = field
  actionError.value = ''
  try {
    const next = await api.deleteProfileMemoryField(field)
    commitMutation(next)
    emit('changed', next)
    ElMessage.success('已删除该条记忆')
  } catch {
    actionError.value = '删除失败，请稍后重试。'
    ElMessage.error('删除失败，请稍后重试')
  } finally {
    busyField.value = null
  }
}

async function clearAll(): Promise<void> {
  if (!canManage.value || busy.value || facts.value.length === 0) {
    return
  }
  try {
    await ElMessageBox.confirm(
      '将清空当前账号的全部长期记忆，后续对话不再使用这些背景信息。',
      '清空全部长期记忆',
      { confirmButtonText: '继续', cancelButtonText: '取消', type: 'warning' }
    )
    await ElMessageBox.confirm(
      `请再次确认：永久删除全部 ${facts.value.length} 条记忆，且无法撤销。`,
      '再次确认清空',
      { confirmButtonText: '确认清空', cancelButtonText: '取消', type: 'error' }
    )
  } catch {
    return
  }
  clearing.value = true
  actionError.value = ''
  try {
    const next = await api.clearProfileMemory()
    commitMutation(next)
    emit('changed', next)
    ElMessage.success('已清空全部长期记忆')
  } catch {
    actionError.value = '清空失败，请稍后重试。'
    ElMessage.error('清空失败，请稍后重试')
  } finally {
    clearing.value = false
  }
}

onMounted(() => {
  void refresh()
})

defineExpose({ refresh })
</script>

<template>
  <section class="memory-panel">
    <header class="memory-panel__head">
      <div>
        <h3>我的长期记忆</h3>
        <p class="memory-panel__sub muted">仅用于后续对话理解你的背景，不代表任何业务授权。</p>
      </div>
      <el-button link type="primary" size="small" :loading="loading" @click="refresh">刷新</el-button>
    </header>

    <el-alert
      v-if="loadError"
      :title="loadError"
      type="error"
      :closable="false"
      show-icon
      class="memory-panel__alert"
    >
      <el-button link type="primary" size="small" @click="refresh">重新加载</el-button>
    </el-alert>
    <el-alert
      v-if="actionError"
      :title="actionError"
      type="error"
      :closable="false"
      show-icon
      class="memory-panel__alert"
    />

    <div v-loading="loading" class="memory-panel__body">
      <el-alert
        v-if="snapshot && !enabled"
        title="长期记忆未开启"
        description="当前仍可正常对话，但不会保存或使用跨会话记忆。"
        type="info"
        :closable="false"
        show-icon
        class="memory-panel__alert"
      />
      <el-alert
        v-if="anonymous"
        title="登录后可跨会话保存"
        description="当前为匿名会话，记忆不会关联到你的账号。"
        type="warning"
        :closable="false"
        show-icon
        class="memory-panel__alert"
      />

      <template v-if="facts.length">
        <ul class="memory-list">
          <li v-for="fact in facts" :key="fact.field" class="memory-fact">
            <div class="memory-fact__main">
              <div class="memory-fact__label">{{ fact.label || fact.field }}</div>
              <div class="memory-fact__value">{{ fact.value }}</div>
              <div
                v-if="formatUpdatedAt(fact.updatedAt)"
                class="memory-fact__time muted"
                :title="fullTime(fact.updatedAt)"
              >
                {{ formatUpdatedAt(fact.updatedAt) }}
              </div>
            </div>
            <el-button
              v-if="canManage"
              link
              type="danger"
              size="small"
              :loading="busyField === fact.field"
              :disabled="busy || !fact.field"
              aria-label="删除该条记忆"
              @click="removeFact(fact)"
            >
              删除
            </el-button>
          </li>
        </ul>
        <el-button
          v-if="canManage"
          class="memory-panel__clear"
          type="danger"
          plain
          size="small"
          :loading="clearing"
          :disabled="busy"
          @click="clearAll"
        >
          清空全部记忆
        </el-button>
      </template>

      <div v-else-if="snapshot && anonymous && !loadError" class="memory-empty">
        <p>当前为匿名会话，不会保存跨会话长期记忆。</p>
      </div>

      <div v-else-if="snapshot && enabled && !loadError" class="memory-empty">
        <p>还没有保存长期记忆。你可以直接在对话中告诉我：</p>
        <ul class="memory-examples">
          <li v-for="example in examples" :key="example">“{{ example }}”</li>
        </ul>
      </div>

      <p v-else-if="!snapshot && !loading && !loadError" class="memory-empty muted">
        暂无记忆数据
      </p>

      <p v-if="snapshot?.updatedAt && facts.length" class="memory-panel__updated muted">
        最近更新：{{ formatUpdatedAt(snapshot.updatedAt) }}
      </p>
    </div>
  </section>
</template>

<style scoped>
.memory-panel {
  background: var(--c-surface);
  border: 1px solid var(--c-line);
  border-radius: var(--r-lg);
  padding: var(--sp-4) var(--sp-5);
  box-shadow: var(--shadow-card);
  min-width: 0;
}

.memory-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}

.memory-panel__head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--c-ink);
}

.memory-panel__sub {
  margin: 4px 0 0;
  font-size: 11px;
  line-height: 1.5;
}

.memory-panel__alert {
  margin-bottom: var(--sp-3);
}

.memory-panel__body {
  min-height: 72px;
}

.memory-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.memory-fact {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 9px 10px;
  border: 1px solid var(--c-line-soft);
  border-radius: var(--r-md);
  background: var(--c-paper);
  min-width: 0;
}

.memory-fact__main {
  flex: 1;
  min-width: 0;
}

.memory-fact__label {
  font-size: 12px;
  font-weight: 600;
  color: var(--c-ink-2);
}

.memory-fact__value {
  margin-top: 3px;
  font-size: 13px;
  line-height: 1.55;
  color: var(--c-ink);
  word-break: break-word;
}

.memory-fact__time {
  margin-top: 4px;
  font-size: 11px;
}

.memory-panel__clear {
  width: 100%;
  margin-top: 10px;
}

.memory-empty {
  padding: 10px 2px;
  font-size: 12px;
  line-height: 1.65;
  color: var(--c-ink-3);
}

.memory-empty p {
  margin: 0 0 8px;
}

.memory-examples {
  margin: 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.memory-panel__updated {
  margin: 8px 0 0;
  font-size: 11px;
}
</style>
