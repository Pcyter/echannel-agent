<script setup lang="ts">
/**
 * 无接口数据来源区块的显式「待接入」占位（design.md D7）。
 * 不显示编造数值、图表或列表，不发起任何请求。
 */
defineProps<{
  title: string
  hint?: string
}>()
</script>

<template>
  <section class="pending-block">
    <header class="pending-block__head">
      <h3>{{ title }}</h3>
      <span class="pending-block__badge">待接入</span>
    </header>
    <div class="pending-block__body">
      <span>{{ hint || '当前接口暂无该区块数据，待接入后展示' }}</span>
    </div>
  </section>
</template>

<style scoped>
.pending-block {
  background: var(--c-surface);
  border: 1px solid var(--c-line);
  border-radius: var(--r-lg);
  padding: var(--sp-4) var(--sp-5);
  box-shadow: var(--shadow-card);
  min-width: 0;
}

.pending-block__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}

.pending-block__head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--c-ink);
}

.pending-block__badge {
  font-size: 11px;
  line-height: 18px;
  padding: 0 8px;
  border-radius: var(--r-pill);
  background: var(--c-paper);
  border: 1px dashed var(--c-line);
  color: var(--c-ink-3);
  flex: none;
}

.pending-block__body {
  min-height: 52px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px dashed var(--c-line);
  border-radius: var(--r-md);
  color: var(--c-ink-3);
  font-size: 12px;
  text-align: center;
  padding: var(--sp-3);
}
</style>
