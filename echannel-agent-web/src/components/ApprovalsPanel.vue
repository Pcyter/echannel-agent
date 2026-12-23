<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api/client'
import type { ApprovalView } from '../types'

/**
 * 待审批（ADR 后续调整）：从对话侧栏挪到需求页标题行动作区，
 * 收成一个带计数的按钮，点开 380px 浮层承载明细与通过/拒绝。
 * 数据仍走 Agent 控制台 /admin/approvals，审批后只刷新本列表，不动需求统计。
 */

const approvals = ref<ApprovalView[]>([])
const error = ref('')
const busy = ref(false)

async function load(): Promise<void> {
  busy.value = true
  error.value = ''
  try {
    approvals.value = await api.approvals()
  } catch (e) {
    approvals.value = []
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    busy.value = false
  }
}

async function decide(id: string, state: 'APPROVED' | 'REJECTED'): Promise<void> {
  if (busy.value) return
  try {
    await api.decide(id, state)
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败'
  }
}

function riskType(risk: string): 'danger' | 'warning' | 'info' {
  if (risk === 'HIGH') return 'danger'
  if (risk === 'MEDIUM') return 'warning'
  return 'info'
}

onMounted(load)

defineExpose({ load })
</script>

<template>
  <el-popover placement="bottom-end" :width="380" trigger="click" popper-class="approvals-pop">
    <template #reference>
      <el-button class="approvals-btn">
        待审批
        <span class="approvals-btn__count" :class="{ 'approvals-btn__count--on': approvals.length > 0 }">
          {{ approvals.length }}
        </span>
      </el-button>
    </template>

    <div class="approvals-panel">
      <div class="approvals-panel__head">
        <strong>待审批 {{ approvals.length }} 项</strong>
        <el-button link size="small" :loading="busy" @click="load">刷新</el-button>
      </div>

      <el-alert v-if="error" type="error" :closable="false" show-icon :title="error" class="approvals-panel__alert" />

      <p v-if="!busy && !error && approvals.length === 0" class="muted approvals-panel__empty">暂无待审批事项</p>

      <article v-for="item in approvals" :key="item.id" class="approval">
        <div class="approval__row">
          <strong class="approval__action">{{ item.action }}</strong>
          <el-tag size="small" :type="riskType(item.risk)">{{ item.risk }}</el-tag>
        </div>
        <p class="muted approval__meta">task {{ item.taskId }} · {{ item.requester }}</p>
        <div class="approval__actions">
          <el-button size="small" type="success" :disabled="busy" @click="decide(item.id, 'APPROVED')">通过</el-button>
          <el-button size="small" type="danger" :disabled="busy" @click="decide(item.id, 'REJECTED')">拒绝</el-button>
        </div>
      </article>

      <p class="muted approval__foot">审批后只刷新本列表，不影响需求统计。</p>
    </div>
  </el-popover>
</template>

<style scoped>
.approvals-btn__count {
  margin-left: 6px;
  padding: 0 7px;
  border-radius: 999px;
  background: #f1f3f7;
  color: var(--muted);
  font-size: 12px;
  line-height: 18px;
}

.approvals-btn__count--on {
  background: var(--warn-soft);
  color: var(--warn);
  font-weight: 600;
}

.approvals-panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.approvals-panel__head strong {
  font-size: 13px;
}

.approvals-panel__alert {
  margin-bottom: 8px;
}

.approvals-panel__empty {
  margin: 0;
  font-size: 12px;
}

.approval {
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 10px;
  margin-bottom: 10px;
}

.approval__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.approval__action {
  font-size: 13px;
}

.approval__meta {
  margin: 4px 0 0;
  font-size: 12px;
}

.approval__actions {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}

.approval__foot {
  margin: 0;
  font-size: 12px;
}
</style>
