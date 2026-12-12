<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api/client'
import type { ApprovalView, HealthSummary, ToolInfo } from '../types'

const summary = ref<HealthSummary | null>(null)
const tools = ref<ToolInfo[]>([])
const approvals = ref<ApprovalView[]>([])
const error = ref('')
const busy = ref(false)

async function refresh() {
  busy.value = true
  error.value = ''
  try {
    const [s, t, a] = await Promise.all([api.summary(), api.tools(), api.approvals()])
    summary.value = s
    tools.value = t
    approvals.value = a
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    busy.value = false
  }
}

async function decide(id: string, state: 'APPROVED' | 'REJECTED') {
  try {
    await api.decide(id, state)
    await refresh()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败'
  }
}

onMounted(refresh)
</script>

<template>
  <aside class="panel">
    <section class="card block">
      <header class="block__head">
        <h2>运行状态</h2>
        <button class="ghost" type="button" :disabled="busy" @click="refresh">
          {{ busy ? '刷新中' : '刷新' }}
        </button>
      </header>

      <p v-if="error" class="errorbox">{{ error }}</p>

      <dl v-if="summary" class="kv">
        <div><dt>环境</dt><dd>{{ summary.env }}</dd></div>
        <div><dt>模型通道</dt><dd>{{ summary.modelProvider }}</dd></div>
        <div><dt>会话存储</dt><dd>{{ summary.sessionStore }}</dd></div>
        <div><dt>工具数</dt><dd>{{ summary.toolCount }}</dd></div>
        <div><dt>默认分级</dt><dd>{{ summary.guardDefaultClass }}</dd></div>
        <div><dt>待审批</dt><dd>{{ summary.pendingApprovals }}</dd></div>
      </dl>
    </section>

    <section class="card block">
      <header class="block__head">
        <h2>工具清单</h2>
      </header>
      <ul class="tools">
        <li v-for="tool in tools" :key="tool.name">
          <div class="tools__row">
            <code>{{ tool.name }}</code>
            <span class="tag" :class="tool.permission === 'READ_ONLY' ? 'tag--ok' : 'tag--danger'">
              {{ tool.permission }}
            </span>
          </div>
          <p class="muted">{{ tool.description }}</p>
        </li>
      </ul>
    </section>

    <section class="card block">
      <header class="block__head">
        <h2>待审批</h2>
      </header>
      <p v-if="approvals.length === 0" class="muted">暂无待审批事项</p>
      <ul class="approvals">
        <li v-for="item in approvals" :key="item.id">
          <div class="approvals__row">
            <strong>{{ item.action }}</strong>
            <span class="tag tag--warn">{{ item.risk }}</span>
          </div>
          <p class="muted">task {{ item.taskId }} · {{ item.requester }}</p>
          <div class="approvals__actions">
            <button class="ok" type="button" @click="decide(item.id, 'APPROVED')">通过</button>
            <button class="danger" type="button" @click="decide(item.id, 'REJECTED')">拒绝</button>
          </div>
        </li>
      </ul>
    </section>
  </aside>
</template>

<style scoped>
.panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 0;
  overflow: auto;
}

.block {
  padding: 14px 16px;
}

.block__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.block__head h2 {
  margin: 0;
  font-size: 14px;
}

.ghost {
  background: transparent;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 4px 10px;
  color: var(--muted);
  font-size: 12px;
}

.errorbox {
  margin: 0 0 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 12px;
}

.kv {
  margin: 0;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px 16px;
}

.kv div {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
}

.kv dt {
  color: var(--muted);
}

.kv dd {
  margin: 0;
  font-weight: 600;
}

.tools,
.approvals {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.tools__row,
.approvals__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.tools code {
  font-family: ui-monospace, "Cascadia Code", Consolas, monospace;
  font-size: 12px;
  color: var(--primary);
}

.tools p,
.approvals p {
  margin: 2px 0 0;
  font-size: 12px;
}

.approvals__actions {
  display: flex;
  gap: 8px;
  margin-top: 6px;
}

.approvals__actions button {
  border: none;
  border-radius: 6px;
  padding: 4px 12px;
  font-size: 12px;
  color: #fff;
}

.approvals__actions .ok {
  background: var(--ok);
}

.approvals__actions .danger {
  background: var(--danger);
}
</style>
