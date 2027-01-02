<script setup lang="ts">
import { ref } from 'vue'
import ChatPanel from '../components/ChatPanel.vue'
import PendingBlock from '../components/PendingBlock.vue'
import UserMemoryPanel from '../components/UserMemoryPanel.vue'

/**
 * AI 助手整页视图（web-console-redesign P6）：
 * - 左侧会话列表与中间对话主体由 ChatPanel(embedded) 复用，保留既有流式/插话/停止/历史能力
 * - 右侧接入当前用户长期记忆；其余上下文仍以「待接入」占位呈现
 */
const memoryPanelRef = ref<InstanceType<typeof UserMemoryPanel> | null>(null)

function refreshMemory(): void {
  void memoryPanelRef.value?.refresh()
}
</script>

<template>
  <div class="ai-view">
    <div class="ai-view__main">
      <ChatPanel embedded @memory-changed="refreshMemory" />
    </div>
    <aside class="ai-view__context" aria-label="上下文">
      <UserMemoryPanel ref="memoryPanelRef" />
      <PendingBlock title="已引用需求" hint="需求引用清单待接口接入" />
      <PendingBlock title="知识来源" hint="知识来源明细待接口接入" />
      <PendingBlock title="本次分析统计" hint="分析统计待接口接入" />
      <PendingBlock title="优先处理建议" hint="优先处理建议待接口接入" />
      <p class="ai-view__disclaimer muted">AI 生成内容可能存在偏差，关键结论请结合需求详情复核。</p>
    </aside>
  </div>
</template>

<style scoped>
.ai-view {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 272px;
  height: calc(100vh - 64px);
  min-height: 560px;
  min-width: 0;
  background: var(--c-surface);
}

.ai-view__main {
  min-width: 0;
  min-height: 0;
}

.ai-view__context {
  border-left: 1px solid var(--c-line);
  background: var(--c-paper);
  padding: var(--sp-4);
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  overflow-y: auto;
  min-width: 0;
}

.ai-view__context-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--fs-13);
}

.ai-view__context-head h3 {
  margin: 0;
  font-size: var(--fs-13);
  color: var(--c-ink);
}

.ai-view__disclaimer {
  margin: auto 0 0;
  font-size: var(--fs-11);
  line-height: 1.6;
}

@media (max-width: 1023px) {
  .ai-view {
    grid-template-columns: minmax(0, 1fr);
    height: auto;
    min-height: calc(100vh - 64px);
  }

  .ai-view__main {
    height: calc(100vh - 64px);
    min-height: 560px;
  }

  .ai-view__context {
    border-left: none;
    border-top: 1px solid var(--c-line);
  }
}
</style>
