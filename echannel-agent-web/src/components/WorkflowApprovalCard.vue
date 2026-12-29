<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import DOMPurify from 'dompurify'
import { marked } from 'marked'
import type { WorkflowView } from '../api/graphWorkflow'

/**
 * 工作流人工中断卡：与对话侧中断交互同一套语言（意见 + 批准/修改/驳回）。
 *
 * 只在流程停在「审批意见已生成、尚未落库」时弹出；驳回必须填写原因，
 * 修改必须给出修改后的意见。决策提交由父组件负责，本组件只做输入校验与展示。
 */

const props = defineProps<{
  modelValue: boolean
  view: WorkflowView | null
  submitting?: boolean
  /** 打开时预填的意见（如抽屉里已填的流转备注） */
  initialOpinion?: string
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'decide', payload: { decision: 'APPROVE' | 'MODIFY' | 'REJECT'; opinion: string }): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})

const opinion = ref('')

watch(
  () => props.view?.workflowId,
  () => {
    opinion.value = props.initialOpinion ?? ''
  }
)

const isExisting = computed(() => props.view?.reviewMode === 'EXISTING')

const title = computed(() => (isExisting.value ? '需求评审确认' : '新建需求审批确认'))

function renderMarkdown(text: string): string {
  if (!text) return ''
  return DOMPurify.sanitize(marked.parse(text, { breaks: true, gfm: true }) as string)
}

const summary = computed(() => renderMarkdown(props.view?.analysis?.trim() || '（本次没有生成分析摘要）'))

const opinionText = computed(() => renderMarkdown(props.view?.approvalOpinion?.trim() || '（本次没有生成审批意见）'))

const traceLink = computed(() => {
  const id = props.view?.workflowId
  return id ? `?view=graph&workflowId=${encodeURIComponent(id)}` : ''
})

function decide(decision: 'APPROVE' | 'MODIFY' | 'REJECT'): void {
  if (props.submitting) {
    return
  }
  const text = opinion.value.trim()
  if (decision === 'REJECT' && !text) {
    ElMessage.warning('驳回必须填写原因')
    return
  }
  if (decision === 'MODIFY' && !text) {
    ElMessage.warning('修改必须填写修改后的审批意见')
    return
  }
  emit('decide', { decision, opinion: text })
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="title"
    width="640px"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    class="wf-approval"
  >
    <div class="wf-approval__body">
      <p class="wf-approval__hint">
        流程已停在人工确认点，尚未写入需求。确认前可以在下方补充意见。
      </p>

      <div class="wf-approval__block">
        <span class="wf-approval__label">需求分析</span>
        <div class="wf-approval__text" v-html="summary" />
      </div>

      <div class="wf-approval__block">
        <span class="wf-approval__label">审批意见</span>
        <div class="wf-approval__text" v-html="opinionText" />
      </div>

      <div v-if="view?.missingFields?.length" class="wf-approval__missing">
        仍需补充：{{ view?.missingFields.join('、') }}
      </div>

      <div class="wf-approval__block">
        <span class="wf-approval__label">意见</span>
        <el-input
          v-model="opinion"
          type="textarea"
          :rows="3"
          maxlength="500"
          show-word-limit
          placeholder="批准可留空（沿用上面的审批意见）；修改填修改后的意见；驳回填驳回原因（必填）"
        />
      </div>

      <p v-if="view?.workflowId" class="wf-approval__trace">
        流程标识：{{ view.workflowId }}
        <a v-if="traceLink" :href="traceLink" target="_blank" rel="noopener">查看流程轨迹</a>
      </p>
    </div>

    <template #footer>
      <el-button :disabled="submitting" @click="visible = false">取消</el-button>
      <el-button type="warning" :loading="submitting" @click="decide('REJECT')">驳回</el-button>
      <el-button :disabled="submitting" @click="decide('MODIFY')">修改后批准</el-button>
      <el-button type="primary" :loading="submitting" @click="decide('APPROVE')">批准</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.wf-approval__body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.wf-approval__hint {
  margin: 0;
  font-size: 12px;
  color: #7a8699;
}

.wf-approval__block {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.wf-approval__label {
  font-size: 12px;
  color: #7a8699;
}

.wf-approval__text {
  font-size: 13px;
  line-height: 1.6;
  word-break: break-word;

  :deep(h3) {
    margin: 8px 0 4px;
    font-size: 13px;
    font-weight: 600;
    color: #303133;
  }

  :deep(h3:first-child) {
    margin-top: 0;
  }

  :deep(ul) {
    margin: 0 0 8px;
    padding-left: 18px;
  }

  :deep(p) {
    margin: 0 0 6px;
  }

  :deep(p:last-child) {
    margin-bottom: 0;
  }
}

.wf-approval__missing {
  font-size: 12px;
  color: #b88230;
}

.wf-approval__trace {
  margin: 0;
  font-size: 12px;
  color: #7a8699;
}

.wf-approval__trace a {
  margin-left: 8px;
}
</style>
