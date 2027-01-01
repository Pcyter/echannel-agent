<script setup lang="ts">
import { computed } from 'vue'
import { DICT_STATUS, STATUS_CODES, dictColor, dictLabel } from '../../rdmp/store'

/**
 * 工作台需求统计看板：
 * - 只展示接口实际返回的状态键，缺失状态不补值
 * - 分布条用纯 CSS 宽度实现，不引入图表库
 */

const props = defineProps<{
  stats: Record<string, number>
  loading: boolean
  error: string
}>()

defineEmits<{ (e: 'retry'): void }>()

interface StatusRow {
  code: string
  label: string
  count: number
  percent: number
  color: string | undefined
}

const rows = computed<StatusRow[]>(() => {
  const data = props.stats
  const keys = Object.keys(data)
  const ordered = [
    ...STATUS_CODES.filter(code => keys.includes(code)),
    ...keys.filter(code => !(STATUS_CODES as readonly string[]).includes(code))
  ]
  const total = ordered.reduce((sum, code) => sum + (Number(data[code]) || 0), 0)
  return ordered.map(code => {
    const count = Number(data[code]) || 0
    return {
      code,
      label: dictLabel(DICT_STATUS, code),
      count,
      percent: total > 0 ? Math.round((count / total) * 1000) / 10 : 0,
      color: dictColor(DICT_STATUS, code)
    }
  })
})

const total = computed(() => rows.value.reduce((sum, row) => sum + row.count, 0))
</script>

<template>
  <div class="board card">
    <div class="board__head">
      <div>
        <h4>需求状态统计</h4>
        <p class="muted">全局口径，仅展示接口返回的状态计数</p>
      </div>
      <el-button size="small" :loading="loading" :disabled="loading" @click="$emit('retry')">刷新</el-button>
    </div>

    <el-alert
      v-if="error"
      type="warning"
      :closable="false"
      show-icon
      title="需求统计暂不可达"
      :description="error"
      class="board__alert"
    >
    </el-alert>
    <div v-if="error" class="board__retry">
      <el-button size="small" @click="$emit('retry')">重试</el-button>
    </div>

    <template v-else>
      <div v-if="loading && rows.length === 0" class="muted board__empty">加载中…</div>
      <template v-else-if="rows.length > 0">
        <div class="stat-grid">
          <div v-for="row in rows" :key="row.code" class="stat-card">
            <span class="stat-card__count">{{ row.count }}</span>
            <span class="stat-card__label">
              <i class="stat-card__dot" :style="{ background: row.color || 'var(--primary)' }"></i>
              {{ row.label }}
            </span>
          </div>
        </div>
        <p v-if="total === 0" class="muted board__empty">暂无需求数据（合计 0）。</p>
        <div v-else class="dist">
          <div class="dist__bar" role="img" aria-label="需求状态分布">
            <span
              v-for="row in rows.filter(r => r.count > 0)"
              :key="row.code"
              class="dist__seg"
              :style="{ width: `${row.percent}%`, background: row.color || 'var(--primary)' }"
              :title="`${row.label} ${row.count}`"
            ></span>
          </div>
          <p class="muted board__total">合计 {{ total }}</p>
        </div>
      </template>
      <p v-else class="muted board__empty">统计接口暂无数据。</p>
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

.stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 10px;
}

.stat-card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.stat-card__count {
  font-size: 20px;
  font-weight: 700;
  line-height: 1.2;
}

.stat-card__label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #7a8699;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.stat-card__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}

.dist {
  margin-top: 12px;
}

.dist__bar {
  display: flex;
  width: 100%;
  height: 10px;
  border-radius: 999px;
  overflow: hidden;
  background: #eef1f6;
}

.dist__seg {
  height: 100%;
  min-width: 2px;
}

.board__total {
  margin: 6px 0 0;
  font-size: 12px;
}

@media (max-width: 1199px) {
  .stat-grid {
    grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  }
}

@media (max-width: 767px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
