<script setup lang="ts">
import { ref } from 'vue'
import ChatPanel from './components/ChatPanel.vue'
import StatusPanel from './components/StatusPanel.vue'
import GatewayView from './views/GatewayView.vue'
import RequirementsView from './views/RequirementsView.vue'
import ProjectsView from './views/ProjectsView.vue'
import DictsView from './views/DictsView.vue'

type ViewName = 'chat' | 'status' | 'requirements' | 'projects' | 'dicts' | 'gateway'

// FE-04~09（ADR-20261213-12）：顶栏扩为多视图切换，默认对话视图；不引入路由库
const activeView = ref<ViewName>('chat')

const views: Array<{ key: ViewName; label: string; note?: string }> = [
  { key: 'chat', label: '对话' },
  { key: 'status', label: '状态' },
  { key: 'requirements', label: '需求' },
  { key: 'projects', label: '项目' },
  { key: 'dicts', label: '字典' },
  { key: 'gateway', label: '网关', note: '只读' }
]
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
      <nav class="topbar__views">
        <button
          v-for="view in views"
          :key="view.key"
          type="button"
          class="topbar__view-btn"
          :class="{ 'topbar__view-btn--active': activeView === view.key }"
          @click="activeView = view.key"
        >
          {{ view.label }}<span v-if="view.note" class="topbar__view-note">{{ view.note }}</span>
        </button>
      </nav>
      <div class="topbar__meta muted">所有回答仅供参考，不构成操作依据</div>
    </header>

    <!-- 对话视图：ChatPanel / StatusPanel 现有功能不动 -->
    <main v-if="activeView === 'chat'" class="layout">
      <ChatPanel />
      <StatusPanel />
    </main>

    <!-- 状态视图（独立放大查看，复用现有面板；v-if 避免双实例重复轮询） -->
    <main v-else-if="activeView === 'status'" class="layout layout--single">
      <StatusPanel />
    </main>

    <!-- RDMP 业务视图（FE-04~09）：详情抽屉内嵌于需求视图 -->
    <RequirementsView v-else-if="activeView === 'requirements'" />
    <ProjectsView v-else-if="activeView === 'projects'" />
    <DictsView v-else-if="activeView === 'dicts'" />

    <GatewayView v-show="activeView === 'gateway'" />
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

.topbar__meta {
  font-size: 12px;
}

.layout {
  flex: 1;
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(320px, 1fr);
  gap: 18px;
  padding: 18px 24px 24px;
  min-height: 0;
}

.layout--single {
  grid-template-columns: minmax(0, 720px);
  margin: 0 auto;
  width: 100%;
}

.topbar__views {
  display: flex;
  gap: 6px;
}

.topbar__view-btn {
  border: 1px solid var(--line);
  background: #fff;
  color: inherit;
  border-radius: 8px;
  padding: 6px 12px;
  font-size: 13px;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  transition: background 0.15s, border-color 0.15s;
}

.topbar__view-btn:hover {
  background: #f5f7fa;
}

.topbar__view-btn--active {
  background: var(--primary);
  border-color: var(--primary);
  color: #fff;
}

.topbar__view-note {
  font-size: 10px;
  line-height: 1;
  padding: 2px 5px;
  border-radius: 4px;
  background: rgba(0, 0, 0, 0.18);
}

.topbar__view-btn:not(.topbar__view-btn--active) .topbar__view-note {
  background: #eef1f6;
  color: #7a8699;
}

@media (max-width: 960px) {
  .layout {
    grid-template-columns: 1fr;
  }
}
</style>
