<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import ChatPanel from './ChatPanel.vue'

/**
 * AI 助手入口（ADR 后续调整）：右下浮动按钮 + 右侧抽屉。
 * 抽屉永远不遮罩：宽度按视口比例算（上限 520px），同时把宽度写进
 * body 的 --ai-drawer-w，由 style.css 让 .shell 让出同样的空白，
 * 页面按钮在任何窗口宽度下都不会被抽屉压住。仅手机宽度（≤640）退回覆盖式。
 */

const MAX_WIDTH = 520
const MIN_WIDTH = 360
const OVERLAY_BREAKPOINT = 640

const open = ref(false)
const drawerWidth = ref(MAX_WIDTH)

function computeWidth(): number {
  const vw = window.innerWidth
  if (vw <= OVERLAY_BREAKPOINT) {
    return vw
  }
  return Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, Math.round(vw * 0.44)))
}

/** 抽屉宽度与页面让位宽度必须同源，避免两处常量漂移 */
function syncLayout(): void {
  drawerWidth.value = computeWidth()
  document.body.style.setProperty('--ai-drawer-w', `${drawerWidth.value}px`)
  const pushed = open.value && window.innerWidth > OVERLAY_BREAKPOINT
  document.body.classList.toggle('ai-drawer-open', pushed)
}

watch(open, syncLayout)

onMounted(() => {
  window.addEventListener('resize', syncLayout)
  syncLayout()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncLayout)
  document.body.classList.remove('ai-drawer-open')
  document.body.style.removeProperty('--ai-drawer-w')
})
</script>

<template>
  <button
    v-show="!open"
    type="button"
    class="ai-fab"
    aria-label="打开 AI 助手"
    title="AI 助手"
    @click="open = true"
  >
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.8"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <path d="M21 11.5a8.4 8.4 0 0 1-9 8.4 9.6 9.6 0 0 1-3.6-.7L3 21l1.9-4.8A8.4 8.4 0 0 1 12 3.1a8.4 8.4 0 0 1 9 8.4Z" />
      <path d="M12 8.6v.01M12 11.4v3" />
    </svg>
  </button>

  <el-drawer
    v-model="open"
    direction="rtl"
    :size="`${drawerWidth}px`"
    :modal="false"
    modal-class="ai-drawer-overlay"
    :with-header="false"
    :close-on-click-modal="false"
    :lock-scroll="false"
    append-to-body
    class="ai-drawer"
  >
    <!-- v-if：关闭即卸载，避免后台重复拉历史会话 -->
    <ChatPanel v-if="open" @close="open = false" />
  </el-drawer>
</template>

<style scoped>
.ai-fab {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 900;
  width: 56px;
  height: 56px;
  border: none;
  border-radius: 50%;
  background: var(--primary);
  color: #fff;
  display: grid;
  place-items: center;
  box-shadow: 0 10px 24px rgba(26, 86, 219, 0.38);
  transition: transform 0.15s, box-shadow 0.15s;
}

.ai-fab:hover {
  transform: translateY(-2px);
  box-shadow: 0 14px 28px rgba(26, 86, 219, 0.45);
}

.ai-fab svg {
  width: 26px;
  height: 26px;
}
</style>
