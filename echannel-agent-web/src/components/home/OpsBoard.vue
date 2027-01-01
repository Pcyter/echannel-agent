<script setup lang="ts">
import { computed } from 'vue'
import type { HealthSummary, ToolInfo } from '../../types'

/**
 * 工作台运行概况：与运维台同接口同口径（摘要五项 + 工具权限计数）。
 * 字段缺失不补占位值；接口失败如实显示「暂不可达」并支持重试。
 */

const props = defineProps<{
  summary: HealthSummary | null
  tools: ToolInfo[]
  loading: boolean
  error: string
  loaded: boolean
}>()

defineEmits<{ (e: 'retry'): void }>()

const summaryItems = computed<{ label: string; value: string }[]>(() => {
  const s = props.summary
  if (!s) return []
  const items: { label: string; value: string }[] = []
  if (s.env) items.push({ label: '环境', value: s.env })
  if (s.modelProvider) items.push({ label: '模型通道', value: s.modelProvider })
  if (s.sessionStore) items.push({ label: '会话存储', value: s.sessionStore })
  if (s.toolCount != null) items.push({ label: '注册工具数', value: String(s.toolCount) })
  if (s.guardDefaultClass) items.push({ label: '默认分级', value: s.guardDefaultClass })
  return items
})

const toolStats = computed(() => {
  const total = props.tools.length
  const readOnly = props.tools.filter(t => t.permission === 'READ_ONLY').length
  return { total, readOnly, write: total - readOnly }
})
</script>

<template>
  <div class="board card">
    <div class="board__head">
      <div>
        <h4>运行概况</h4>
        <p class="muted">运行摘要与注册工具统计，口径与运维台一致</p>
      </div>
      <el-button size="small" :loading="loading" :disabled="loading" @click="$emit('retry')">刷新</el-button>
    </div>

    <el-alert
      v-if="error"
      type="warning"
      :closable="false"
      show-icon
      title="运维接口暂不可达（8081 可能未启动或网关地址已改），请稍后重试。"
      :description="error"
      class="board__alert"
    />
    <div v-if="error" class="board__retry">
      <el-button size="small" @click="$emit('retry')">重试</el-button>
    </div>

    <template v-else>
      <div v-if="loading && summaryItems.length === 0" class="muted board__empty">加载中…</div>
      <template v-else-if="summaryItems.length > 0 || loaded">
        <div v-if="summaryItems.length > 0" class="ops-grid">
          <div v-for="item in summaryItems" :key="item.label" class="ops-item">
            <span class="ops-item__value">{{ item.value }}</span>
            <span class="ops-item__label">{{ item.label }}</span>
          </div>
        </div>
        <div v-if="loaded" class="ops-tools">
          <span class="tag">工具总数 {{ toolStats.total }}</span>
          <span class="tag tag--ok">只读 {{ toolStats.readOnly }}</span>
          <span class="tag tag--warn">写操作 {{ toolStats.write }}</span>
        </div>
        <p v-if="summaryItems.length === 0 && loaded" class="muted board__empty">运行摘要未返回任何字段。</p>
      </template>
      <p v-else class="muted board__empty">运行摘要暂无数据。</p>
    </template>
  </div>
</template>

<style scoped>
.board {
  padding: 14px 16px;
  min-width: 0;
}

.board__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.board__head h4 {
  margin: 0 0 2px;
  font-size: 14px;
}

.board__head p {
  margin: 0;
  font-size: 12px;
}

.board__alert {
  margin-bottom: 8px;
}

.board__retry {
  display: flex;
  justify-content: flex-start;
}

.board__empty {
  margin: 8px 0 0;
  font-size: 12px;
}

.ops-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 10px;
}

.ops-item {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.ops-item__value {
  font-size: 16px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ops-item__label {
  font-size: 12px;
  color: #7a8699;
}

.ops-tools {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}

@media (max-width: 767px) {
  .ops-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
