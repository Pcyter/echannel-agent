<script setup lang="ts">
import { onMounted, ref } from 'vue'
import AssistantDock from './components/AssistantDock.vue'
import RequirementsView from './views/RequirementsView.vue'
import DictsView from './views/DictsView.vue'
import GraphWorkflowView from './views/GraphWorkflowView.vue'

/**
 * 控制台外壳（ADR 后续调整，替代 ADR-20261213-12 的顶栏多视图）：
 * - 顶栏约束修订为「品牌 + 至多两个文字按钮」：需求/字典/流程视图之间切换，
 *   任一时刻只显示另外两个入口，避免顶栏变成菜单
 * - 对话不再是视图，收进右下浮动按钮 + 右侧抽屉（AssistantDock）
 * - 运行状态、工具清单界面下线，相关接口保留
 * - 流程视图支持 ?view=graph&workflowId=xxx 深链直达
 */
type ViewName = 'requirements' | 'dicts' | 'graph'

const activeView = ref<ViewName>('requirements')

function switchTo(view: ViewName): void {
  activeView.value = view
}

onMounted(() => {
  const params = new URLSearchParams(window.location.search)
  if (params.get('view') === 'graph') {
    activeView.value = 'graph'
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
      </div>
    </header>

    <main class="main">
      <RequirementsView v-if="activeView === 'requirements'" />
      <DictsView v-else-if="activeView === 'dicts'" />
      <GraphWorkflowView v-else />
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
