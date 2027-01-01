<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '../api/client'
import { errText } from '../rdmp/errors'
import PendingBlock from '../components/PendingBlock.vue'
import type { HealthSummary, ToolInfo } from '../types'

/**
 * 运维台（只读）：把 `/api/v1/admin` 的两个查询端点接回界面。
 * - 运行摘要来自 `GET /api/v1/admin/health/summary`（环境/模型通道/会话存储/工具数/默认分级）
 * - 工具清单来自 `GET /api/v1/admin/tools`（名称/权限/超时/结果上限/描述）
 * - 页面不提供任何写操作；接口不可达时按失败如实提示，不显示占位假数据。
 */

const summary = ref<HealthSummary | null>(null)
const tools = ref<ToolInfo[]>([])
const loading = ref(false)
const error = ref('')
const loadedAt = ref('')

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const [s, t] = await Promise.all([api.summary(), api.tools()])
    summary.value = s
    tools.value = t
    loadedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  } catch (err) {
    summary.value = null
    tools.value = []
    error.value = errText(err)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
})

const stats = computed<{ label: string; value: string }[]>(() => {
  const s = summary.value
  if (!s) return []
  return [
    { label: '环境', value: s.env },
    { label: '模型通道', value: s.modelProvider },
    { label: '会话存储', value: s.sessionStore },
    { label: '注册工具数', value: String(s.toolCount) },
    { label: '默认分级', value: s.guardDefaultClass }
  ]
})

const readOnlyCount = computed(() => tools.value.filter(t => t.permission === 'READ_ONLY').length)
const writeCount = computed(() => tools.value.length - readOnlyCount.value)

function permText(permission: string): string {
  if (permission === 'READ_ONLY') return '只读'
  if (permission === 'WRITE') return '写操作'
  return permission
}

function permTagType(permission: string): 'success' | 'warning' {
  return permission === 'READ_ONLY' ? 'success' : 'warning'
}
</script>

<template>
  <div class="status-view">
    <div class="status-view__head">
      <div>
        <h2>运维台</h2>
        <p class="muted">
          只读视图：数据来自 <code>/api/v1/admin/health/summary</code> 与 <code>/api/v1/admin/tools</code>，
          页面不含任何写操作或流程推进。
        </p>
      </div>
      <div class="status-view__actions">
        <span
          class="status-pill"
          :class="{ 'status-pill--error': !!error, 'status-pill--ok': !!summary && !error }"
        >
          <span class="status-pill__dot" aria-hidden="true" />
          {{ error ? '接口暂不可达' : summary ? '核心系统运行正常' : '检查中' }}
        </span>
        <span v-if="loadedAt" class="muted status-view__time">最近刷新 {{ loadedAt }}</span>
        <el-button size="small" :loading="loading" :disabled="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-alert
      v-if="error"
      type="warning"
      :closable="false"
      show-icon
      title="运维接口暂不可达（8081 可能未启动或网关地址已改），请稍后刷新重试。"
      :description="error"
      class="status-view__alert"
    />

    <div v-loading="loading && !summary" class="status-view__block">
      <div v-if="stats.length > 0" class="status-cards">
        <div v-for="item in stats" :key="item.label" class="status-card">
          <span class="status-card__value">{{ item.value }}</span>
          <span class="status-card__label">{{ item.label }}</span>
        </div>
      </div>
      <p v-else-if="!loading" class="muted">运行摘要暂无数据。</p>
    </div>

    <div class="status-view__block">
      <div class="status-view__block-head">
        <h3>工具清单</h3>
        <p v-if="tools.length > 0" class="muted">
          共 {{ tools.length }} 个：只读 {{ readOnlyCount }} 个、写操作 {{ writeCount }} 个；写操作默认拒绝，需在对话请求里显式授权。
        </p>
      </div>

      <el-table v-loading="loading && tools.length === 0" :data="tools" border stripe empty-text="暂无工具数据">
        <el-table-column prop="name" label="工具名" width="220">
          <template #default="{ row }">
            <code>{{ row.name }}</code>
          </template>
        </el-table-column>
        <el-table-column label="权限" width="100">
          <template #default="{ row }">
            <el-tag :type="permTagType(row.permission)" size="small">{{ permText(row.permission) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="超时" width="90">
          <template #default="{ row }">{{ row.timeoutSeconds }}s</template>
        </el-table-column>
        <el-table-column label="结果上限" width="110">
          <template #default="{ row }">{{ row.maxResultBytes }} B</template>
        </el-table-column>
        <el-table-column prop="description" label="用途与边界" min-width="320" show-overflow-tooltip />
      </el-table>
    </div>

    <div class="status-view__pending">
      <PendingBlock title="请求量 / 响应时间曲线" hint="时序指标待接口接入" />
      <PendingBlock title="实时告警" hint="告警列表与规则待接口接入" />
      <PendingBlock title="定时任务" hint="调度任务状态待接口接入" />
      <PendingBlock title="服务健康度" hint="微服务可用率明细待接口接入" />
      <PendingBlock title="值班日历" hint="值班排班待接口接入" />
    </div>
  </div>
</template>

<style scoped>
.status-view {
  padding: 18px 24px 24px;
  max-width: 1280px;
  margin: 0 auto;
  width: 100%;
  min-width: 0;
}

.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 11px;
  border-radius: var(--r-pill);
  border: 1px solid var(--c-line);
  background: var(--c-surface);
  color: var(--c-ink-2);
  font-size: var(--fs-12);
  white-space: nowrap;
}

.status-pill__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--c-ink-3);
}

.status-pill--ok .status-pill__dot {
  background: var(--c-accent);
}

.status-pill--error .status-pill__dot {
  background: var(--c-red);
}

.status-view__pending {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-3);
}

@media (max-width: 1100px) {
  .status-view__pending {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 767px) {
  .status-view {
    padding: 12px 14px 18px;
  }

  .status-view__pending {
    grid-template-columns: minmax(0, 1fr);
  }

  .status-view__block-head {
    flex-direction: column;
    gap: 4px;
  }
}

.status-view__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.status-view__head h2 {
  margin: 0 0 4px;
  font-size: 18px;
}

.status-view__head p {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
}

.status-view__head code {
  background: var(--c-paper);
  border-radius: var(--r-sm);
  padding: 1px 4px;
  font-size: var(--fs-12);
}

.status-view__actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}

.status-view__time {
  font-size: 12px;
}

.status-view__alert {
  margin-bottom: 14px;
}

.status-view__block {
  margin-bottom: 20px;
  min-height: 8px;
}

.status-view__block-head {
  display: flex;
  align-items: baseline;
  gap: 12px;
  margin-bottom: 10px;
}

.status-view__block-head h3 {
  margin: 0;
  font-size: 15px;
}

.status-view__block-head p {
  margin: 0;
  font-size: 12px;
}

.status-cards {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}

.status-card {
  background: var(--c-surface);
  border: 1px solid var(--c-line);
  border-radius: var(--r-lg);
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  box-shadow: var(--shadow-card);
}

.status-card__value {
  font-size: var(--fs-20);
  font-weight: 700;
  color: var(--c-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.status-card__label {
  font-size: var(--fs-12);
  color: var(--c-ink-3);
}

@media (max-width: 900px) {
  .status-cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
