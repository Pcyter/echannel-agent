<script setup lang="ts">
import { onMounted, ref } from 'vue'
import AssistantDock from './components/AssistantDock.vue'
import RequirementsView from './views/RequirementsView.vue'
import DictsView from './views/DictsView.vue'
import GraphWorkflowView from './views/GraphWorkflowView.vue'
import StatusView from './views/StatusView.vue'

/**
 * 控制台外壳（ADR 后续调整，替代 ADR-20261213-12 的顶栏多视图）：
 * - 顶栏约束再次修订为「品牌 + 至多三个文字按钮」：需求/字典/流程/运维台之间切换，
 *   任一时刻只显示另外三个入口，避免顶栏变成菜单
 * - 对话不再是视图，收进右下浮动按钮 + 右侧抽屉（AssistantDock）
 * - 运行摘要与工具清单集中在「运维台」只读视图，接 `/api/v1/admin` 的 summary 与 tools
 * - 流程视图支持 ?view=graph&workflowId=xxx 深链直达
 */
type ViewName = 'requirements' | 'dicts' | 'graph' | 'status'

const activeView = ref<ViewName>('requirements')

function switchTo(view: ViewName): void {
  activeView.value = view
}

onMounted(() => {
  const params = new URLSearchParams(window.location.search)
  const view = params.get('view')
  if (view === 'graph') {
    activeView.value = 'graph'
  } else if (view === 'status') {
    activeView.value = 'status'
  } else if (view === 'dicts') {
    activeView.value = 'dicts'
  }
})
</script>

<template>
  <div class="shell">
    <header class="topbar">
      <div class="brand">
        <span class="brand__mark">EA</span>
        <div>
          <h1>echannel-agent</h1>
          <p class="muted">电子渠道 Agent 能力底座（P0）</p>
        </div>
      </div>
      <div class="topbar__right">
        <span class="topbar__meta muted">所有回答仅供参考，不构成操作依据</span>
        <button
          v-if="activeView !== 'requirements'"
          type="button"
          class="topbar__link"
          @click="switchTo('requirements')"
        >
          返回需求
        </button>
        <button
          v-if="activeView !== 'dicts'"
          type="button"
          class="topbar__link"
          @click="switchTo('dicts')"
        >
          字典维护
        </button>
        <button v-if="activeView !== 'graph'" type="button" class="topbar__link" @click="switchTo('graph')">
          流程视图
        </button>
        <button v-if="activeView !== 'status'" type="button" class="topbar__link" @click="switchTo('status')">
          运维台
        </button>
      </div>
    </header>

    <main class="main">
      <RequirementsView v-if="activeView === 'requirements'" />
      <DictsView v-else-if="activeView === 'dicts'" />
      <GraphWorkflowView v-else-if="activeView === 'graph'" />
      <StatusView v-else />
    </main>

    <AssistantDock />
  </div>
</template>

<style scoped>
.shell {
  min-height: 100%;
  display: flex;
  flex-direction: column;
}

.topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 24px;
  background: #fff;
  border-bottom: 1px solid var(--line);
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
}

.brand__mark {
  width: 38px;
  height: 38px;
  border-radius: 9px;
  background: var(--primary);
  color: #fff;
  display: grid;
  place-items: center;
  font-weight: 700;
  letter-spacing: 0.5px;
}

.brand h1 {
  margin: 0;
  font-size: 17px;
  line-height: 1.3;
}

.brand p {
  margin: 0;
  font-size: 12px;
}

.topbar__right {
  display: flex;
  align-items: center;
  gap: 18px;
}

.topbar__meta {
  font-size: 12px;
}

.topbar__link {
  background: none;
  border: none;
  padding: 4px 2px;
  color: var(--primary);
  font-size: 13px;
  border-bottom: 1px solid transparent;
}

.topbar__link:hover {
  border-bottom-color: var(--primary);
}

.main {
  flex: 1;
  min-height: 0;
}

@media (max-width: 640px) {
  .topbar {
    padding: 10px 14px;
  }

  .topbar__meta {
    display: none;
  }
}
</style>
