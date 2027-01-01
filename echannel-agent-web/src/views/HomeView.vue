<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api/client'
import { requirementStats } from '../api/rdmp'
import { userOptions } from '../rdmp/store'
import { errText } from '../rdmp/errors'
import type { HealthSummary, ToolInfo } from '../types'
import StatsBoard from '../components/home/StatsBoard.vue'
import OpsBoard from '../components/home/OpsBoard.vue'
import PendingBlock from '../components/PendingBlock.vue'

/**
 * 工作台首页（缺省落地视图）：仅保留数据看板（需求状态统计 + 运行概况）。
 * - 各区块独立加载/独立失败/局部重试，任一接口失败不影响其它区块
 * - 模块入口由顶栏承担，首页不重复展示模块导航与需求列表
 * - 不新增后端接口、不引入图表库/路由库/全局状态库
 */

// ---------- 需求统计（独立区块） ----------

const stats = ref<Record<string, number>>({})
const statsLoading = ref(false)
const statsError = ref('')

async function loadStats(): Promise<void> {
  statsLoading.value = true
  statsError.value = ''
  try {
    stats.value = await requirementStats(userOptions())
  } catch (err) {
    stats.value = {}
    statsError.value = errText(err)
  } finally {
    statsLoading.value = false
  }
}

// ---------- 运行概况（独立区块） ----------

const summary = ref<HealthSummary | null>(null)
const tools = ref<ToolInfo[]>([])
const opsLoading = ref(false)
const opsError = ref('')
const opsLoaded = ref(false)

async function loadOps(): Promise<void> {
  opsLoading.value = true
  opsError.value = ''
  try {
    const [s, t] = await Promise.all([api.summary(), api.tools()])
    summary.value = s
    tools.value = t
    opsLoaded.value = true
  } catch (err) {
    summary.value = null
    tools.value = []
    opsLoaded.value = false
    opsError.value = errText(err)
  } finally {
    opsLoading.value = false
  }
}

// ---------- 整页刷新 ----------

const refreshing = ref(false)

async function refreshAll(): Promise<void> {
  if (refreshing.value) return
  refreshing.value = true
  try {
    await Promise.all([loadStats(), loadOps()])
  } finally {
    refreshing.value = false
  }
}

onMounted(() => {
  void loadStats()
  void loadOps()
})
</script>

<template>
  <div class="home-view">
    <div class="home-view__head">
      <div>
        <h2>工作台</h2>
        <p class="muted">需求看板与运行概况；各区块独立加载，失败时如实提示并可单独重试。</p>
      </div>
      <div class="home-view__actions">
        <el-button :loading="refreshing" :disabled="refreshing" @click="refreshAll">刷新</el-button>
      </div>
    </div>

    <section class="home-section" aria-label="工作台看板">
      <div class="home-grid">
        <div class="home-grid__col">
          <StatsBoard :stats="stats" :loading="statsLoading" :error="statsError" @retry="loadStats" />
          <PendingBlock title="待你决策" hint="待办决策队列与剩余时限待接口接入" />
          <PendingBlock title="需求流转趋势" hint="近 7 天新增与关闭趋势待接口接入" />
        </div>
        <div class="home-grid__col">
          <OpsBoard
            :summary="summary"
            :tools="tools"
            :loading="opsLoading"
            :error="opsError"
            :loaded="opsLoaded"
            @retry="loadOps"
          />
          <PendingBlock title="本周交付脉搏" hint="按计划推进占比待接口接入" />
          <PendingBlock title="团队动态" hint="全局动态流待接口接入" />
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.home-view {
  padding: 18px 24px 24px;
  max-width: 1280px;
  margin: 0 auto;
  width: 100%;
  min-width: 0;
  container-type: inline-size;
}

.home-view__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}

.home-view__head h2 {
  margin: 0 0 4px;
  font-size: 16px;
}

.home-view__head p {
  margin: 0;
  font-size: 12px;
}

.home-view__actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
}

.home-section {
  margin-bottom: 18px;
  min-width: 0;
}

.home-section h3 {
  margin: 0 0 10px;
  font-size: 14px;
  color: var(--text);
}

.home-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 12px;
  min-width: 0;
  align-items: start;
}

.home-grid__col {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}

/* 主内容实际宽度（容器查询）降列：AI 抽屉让位挤压主内容时自动生效 */
@container (min-width: 1100px) {
  .home-grid {
    grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr);
  }
}

@supports not (container-type: inline-size) {
  @media (min-width: 1200px) {
    .home-grid {
      grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr);
    }
  }
}

@media (max-width: 767px) {
  .home-view {
    padding: 12px 14px 18px;
  }

  .home-view__head {
    flex-direction: column;
    align-items: stretch;
  }

  .home-view__actions {
    justify-content: flex-start;
  }
}
</style>
