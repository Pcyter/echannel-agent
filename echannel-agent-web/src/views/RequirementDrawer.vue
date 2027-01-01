<script setup lang="ts">
import { computed, reactive, ref, watch, type Component } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ChatDotRound, Edit, More, Plus, Right } from '@element-plus/icons-vue'
import { ApiError } from '../api/http'
import PendingBlock from '../components/PendingBlock.vue'
import {
  createComment,
  getRequirement,
  listComments,
  listHistory,
  transitionRequirement,
  updateRequirement,
  type CommentView,
  type HistoryView,
  type RequirementDetail
} from '../api/rdmp'
import {
  ACTION_LABELS,
  DICT_PRIORITY,
  DICT_STATUS,
  DICT_TYPE,
  TRANSITIONS,
  currentUser,
  dictColor,
  dictItems,
  dictLabel,
  errorText,
  userOptions
} from '../rdmp/store'
import { errText } from '../rdmp/errors'
import {
  WORKFLOW_WRITE_ENABLED,
  decideWorkflow,
  releaseWorkflowId,
  submitWorkflow,
  workflowIdFor,
  type WorkflowView
} from '../api/graphWorkflow'
import WorkflowApprovalCard from '../components/WorkflowApprovalCard.vue'
import { useMediaQuery } from '../home/useMediaQuery'

/**
 * S2-S4：需求详情抽屉（内嵌于需求视图，ADR-20261213-12）。
 * 字段编辑带 version（1005 提示并刷新）；流转按状态机 + reviewer 显隐；评论正序；历史倒序时间线（枚举经字典翻译）。
 */

const props = defineProps<{ modelValue: boolean; reqId: number | null }>()
const emit = defineEmits<{ (e: 'update:modelValue', v: boolean): void; (e: 'changed'): void }>()

/** 窄屏（<768px）抽屉全宽展示，宽屏保持 640px */
const narrow = useMediaQuery('(max-width: 767px)')

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})

// ---------- 详情加载 ----------

const detail = ref<RequirementDetail | null>(null)
const loading = ref(false)
const loadError = ref('')

async function loadDetail(): Promise<void> {
  if (props.reqId == null) return
  loading.value = true
  loadError.value = ''
  try {
    detail.value = await getRequirement(props.reqId, userOptions())
    fillEditForm()
  } catch (err) {
    detail.value = null
    loadError.value = errText(err)
  } finally {
    loading.value = false
  }
}

// ---------- 字段编辑（S2，乐观锁 version） ----------

const editForm = reactive({
  title: '',
  description: '',
  type: '',
  priority: '',
  owner: '',
  reviewer: '',
  expectDate: ''
})

function fillEditForm(): void {
  const r = detail.value?.requirement
  if (!r) return
  editForm.title = r.title ?? ''
  editForm.description = r.description ?? ''
  editForm.type = r.type ?? ''
  editForm.priority = r.priority ?? ''
  editForm.owner = r.owner ?? ''
  editForm.reviewer = r.reviewer ?? ''
  editForm.expectDate = r.expectDate ?? ''
}

const saving = ref(false)

async function saveEdit(): Promise<void> {
  const r = detail.value?.requirement
  if (!r || saving.value) return
  if (!editForm.title.trim()) {
    ElMessage.warning('标题不能为空')
    return
  }
  saving.value = true
  const before = detail.value
  try {
    const updated = await updateRequirement(
      r.id,
      {
        version: r.version,
        title: editForm.title.trim(),
        description: editForm.description.trim(),
        type: editForm.type || undefined,
        priority: editForm.priority || undefined,
        owner: editForm.owner.trim() || undefined,
        reviewer: editForm.reviewer.trim() || undefined,
        expectDate: editForm.expectDate || undefined
      },
      userOptions()
    )
    ElMessage.success('已保存')
    detail.value = before ? { ...before, requirement: updated } : null
    fillEditForm()
    emit('changed')
  } catch (err) {
    if (err instanceof ApiError && err.code === 1005) {
      // 1005：数据已被他人修改 → 提示并自动刷新详情（S2）
      ElMessage.error(errorText(1005, err.message))
      await loadDetail()
      await loadHistory()
      emit('changed')
    } else {
      ElMessage.error(errText(err))
    }
  } finally {
    saving.value = false
  }
}

const terminal = computed(() => {
  const s = detail.value?.requirement.status
  return s === 'CLOSED' || s === 'CANCELLED'
})

// ---------- 流转（S3：状态机 + reviewer 显隐） ----------

interface ActionDef {
  action: string
  label: string
  kind: 'primary' | 'success' | 'warning' | 'danger' | 'info'
}

const ACTION_DEFS: Record<string, ActionDef> = {
  submit_review: { action: 'submit_review', label: ACTION_LABELS.submit_review, kind: 'primary' },
  approve: { action: 'approve', label: ACTION_LABELS.approve, kind: 'success' },
  reject: { action: 'reject', label: ACTION_LABELS.reject, kind: 'warning' },
  cancel: { action: 'cancel', label: ACTION_LABELS.cancel, kind: 'danger' },
  start_dev: { action: 'start_dev', label: ACTION_LABELS.start_dev, kind: 'primary' },
  accept: { action: 'accept', label: ACTION_LABELS.accept, kind: 'success' },
  close: { action: 'close', label: ACTION_LABELS.close, kind: 'info' },
  rework: { action: 'rework', label: ACTION_LABELS.rework, kind: 'warning' }
}

/** approve/reject 仅审批人（reviewer==当前用户）可见（C05 软约束的前端面） */
function visibleActions(): ActionDef[] {
  const r = detail.value?.requirement
  if (!r) return []
  const actions = TRANSITIONS[r.status] ?? []
  const isReviewer = r.reviewer != null && r.reviewer !== '' && r.reviewer === currentUser()
  return actions
    .filter(a => (a === 'approve' || a === 'reject') ? isReviewer : true)
    .map(a => ACTION_DEFS[a])
    .filter((d): d is ActionDef => d != null)
}

const transitionRemark = ref('')
const transiting = ref('')

// ---------- 既有需求评审走工作流（开关开启时） ----------

const reviewApprovalVisible = ref(false)
const reviewApprovalView = ref<WorkflowView | null>(null)
const reviewSubmitting = ref(false)
let reviewIntent = ''
let reviewAction = ''

/** 通过/驳回先经工作流预检（状态 + 版本），再由中断卡确认，确认后才执行流转。 */
async function startReviewWorkflow(action: string): Promise<void> {
  const r = detail.value?.requirement
  if (!r) return
  transiting.value = action
  const intent = `review:${r.id}:${action}`
  try {
    const confirmed = await ElMessageBox.confirm(
      `将经审批流程执行「${ACTION_LABELS[action] ?? action}」，需要你在下一步确认。流程不会直接改写数据面。`,
      '确认提交审批流程',
      { confirmButtonText: '继续', cancelButtonText: '取消', type: 'warning' }
    ).catch(() => false)
    if (!confirmed) {
      return
    }
    const view = await submitWorkflow(
      {
        workflowId: workflowIdFor(intent),
        mode: 'existing',
        requirementId: String(r.id),
        reqCode: r.reqCode,
        // 携带当前版本：停留期间被他人修改时预检会拒绝流转
        version: r.version
      },
      { userId: currentUser(), timeoutMs: 120_000 }
    )
    if (view.status === 'AWAITING_APPROVAL') {
      reviewIntent = intent
      reviewAction = action
      reviewApprovalView.value = view
      reviewApprovalVisible.value = true
      return
    }
    if (view.status === 'FAILED') {
      releaseWorkflowId(intent)
      ElMessage.error(view.failure || '评审未完成，请稍后重试')
      return
    }
    if (view.status === 'NEEDS_INPUT') {
      ElMessage.warning(`仍需补充：${view.missingFields.join('、') || '必填信息'}`)
      return
    }
    ElMessage.warning(view.failure || `流程状态：${view.status}`)
  } catch (err) {
    ElMessage.error(errText(err))
  } finally {
    transiting.value = ''
  }
}

/** 中断卡决策：批准/修改后执行流转，驳回按驳回处理并不写入。 */
async function onReviewDecide(payload: {
  decision: 'APPROVE' | 'MODIFY' | 'REJECT'
  opinion: string
}): Promise<void> {
  const view = reviewApprovalView.value
  if (!view || reviewSubmitting.value) return
  reviewSubmitting.value = true
  try {
    const result = await decideWorkflow(
      view.workflowId,
      { decision: payload.decision, opinion: payload.opinion },
      { userId: currentUser(), timeoutMs: 120_000 }
    )
    if (result.status === 'AWAITING_APPROVAL') {
      reviewApprovalView.value = result
      ElMessage.error(result.failure || '评审决策未被接受，请检查后重试')
      return
    }
    reviewApprovalVisible.value = false
    reviewApprovalView.value = null
    releaseWorkflowId(reviewIntent)
    if (result.status === 'PERSISTED' || result.status === 'REJECTED') {
      ElMessage.success(`${ACTION_LABELS[reviewAction] ?? '评审'} 已提交`)
      transitionRemark.value = ''
      await loadDetail()
      await loadHistory()
      emit('changed')
      return
    }
    ElMessage.error(result.failure || '评审未完成，请稍后重试')
  } catch (err) {
    ElMessage.error(errText(err))
  } finally {
    reviewSubmitting.value = false
  }
}

async function doTransition(action: string): Promise<void> {
  const r = detail.value?.requirement
  if (!r || transiting.value !== '') return
  if (WORKFLOW_WRITE_ENABLED && (action === 'approve' || action === 'reject')) {
    await startReviewWorkflow(action)
    return
  }
  transiting.value = action
  const before = detail.value
  try {
    const updated = await transitionRequirement(
      r.id,
      { action, remark: transitionRemark.value.trim() || undefined, version: r.version },
      userOptions()
    )
    ElMessage.success(`${ACTION_LABELS[action] ?? action} 成功`)
    transitionRemark.value = ''
    detail.value = before ? { ...before, requirement: updated } : null
    fillEditForm()
    await loadHistory()
    emit('changed')
  } catch (err) {
    if (err instanceof ApiError && err.code === 1005) {
      ElMessage.error(errorText(1005, err.message))
      await loadDetail()
      await loadHistory()
      emit('changed')
    } else if (err instanceof ApiError && err.code === 1008) {
      ElMessage.error(errorText(1008, err.message))
    } else {
      ElMessage.error(errText(err))
    }
  } finally {
    transiting.value = ''
  }
}

// ---------- 评论（S4：正序 + 发表刷新） ----------

const comments = ref<CommentView[]>([])
const commentDraft = ref('')
const posting = ref(false)

async function loadComments(): Promise<void> {
  if (props.reqId == null) return
  try {
    comments.value = await listComments(props.reqId, userOptions())
  } catch {
    comments.value = []
  }
}

async function postComment(): Promise<void> {
  const r = detail.value?.requirement
  if (!r || posting.value) return
  const content = commentDraft.value.trim()
  if (!content) {
    ElMessage.warning('评论内容不能为空')
    return
  }
  posting.value = true
  try {
    await createComment(r.id, content, userOptions())
    commentDraft.value = ''
    await loadComments()
    await loadHistory()
    emit('changed')
  } catch (err) {
    ElMessage.error(errText(err))
  } finally {
    posting.value = false
  }
}

// ---------- 历史时间线（S4：action 图标区分 + 枚举字典翻译） ----------

const history = ref<HistoryView[]>([])

async function loadHistory(): Promise<void> {
  if (props.reqId == null) return
  try {
    history.value = await listHistory(props.reqId, userOptions())
  } catch {
    history.value = []
  }
}

const HISTORY_ACTION_META: Record<string, { label: string; type: 'primary' | 'success' | 'warning' | 'info'; icon: Component }> = {
  CREATE: { label: '创建', type: 'primary', icon: Plus },
  UPDATE: { label: '编辑', type: 'warning', icon: Edit },
  TRANSITION: { label: '流转', type: 'success', icon: Right },
  COMMENT: { label: '评论', type: 'info', icon: ChatDotRound }
}

function historyMeta(action: string): { label: string; type: 'primary' | 'success' | 'warning' | 'info'; icon: Component } {
  return HISTORY_ACTION_META[action] ?? { label: action, type: 'info', icon: More }
}

/** 历史 field 为枚举（type/priority/status）时经字典翻译，缺失回退 code（BR-14） */
function historyValue(field: string, value: string | null): string {
  if (value == null || value === '') return '空'
  if (field === 'type') return dictLabel(DICT_TYPE, value)
  if (field === 'priority') return dictLabel(DICT_PRIORITY, value)
  if (field === 'status') return dictLabel(DICT_STATUS, value)
  return value
}

const FIELD_LABELS: Record<string, string> = {
  title: '标题',
  description: '描述',
  type: '类型',
  priority: '优先级',
  status: '状态',
  owner: '负责人',
  reviewer: '审批人',
  expectDate: '期望日期'
}

function fieldLabel(field: string | null): string {
  return (field && FIELD_LABELS[field]) || field || ''
}

// ---------- 打开/关闭 ----------

const activeTab = ref('detail')

watch(
  () => [props.modelValue, props.reqId] as const,
  ([v, id]) => {
    if (v && id != null) {
      activeTab.value = 'detail'
      transitionRemark.value = ''
      void loadDetail()
      void loadComments()
      void loadHistory()
    }
  }
)


const statusColor = computed(() => dictColor(DICT_STATUS, detail.value?.requirement.status))

const typeItems = computed(() => dictItems(DICT_TYPE))
const priorityItems = computed(() => dictItems(DICT_PRIORITY))
</script>

<template>
  <el-drawer v-model="visible" title="需求详情" :size="narrow ? '100%' : '640px'" :close-on-click-modal="false">
    <div v-loading="loading">
      <el-alert v-if="loadError" type="error" :closable="false" show-icon :title="loadError" class="drawer__alert" />

      <template v-if="detail">
        <!-- 概要：编码/状态/版本 -->
        <div class="drawer__summary">
          <div class="drawer__summary-line">
            <el-tag
              :color="statusColor"
              :style="statusColor ? 'color:#fff;border:none' : ''"
              effect="dark"
              size="large"
            >
              {{ dictLabel(DICT_STATUS, detail.requirement.status) }}
            </el-tag>
            <span class="drawer__code">{{ detail.requirement.reqCode }}</span>
            <span class="muted">v{{ detail.requirement.version }}</span>
          </div>
          <p class="muted drawer__meta">
            提报人 {{ detail.requirement.reporter ?? '-' }} · 负责人 {{ detail.requirement.owner ?? '-' }} · 审批人
            {{ detail.requirement.reviewer ?? '-' }}（当前用户 {{ currentUser() }}）
          </p>
        </div>

        <div class="drawer__pending">
          <PendingBlock title="验收标准清单" hint="结构化验收标准待接口接入" />
          <PendingBlock title="AI 评审预检" hint="评审冲突预检待接口接入" />
        </div>

        <el-tabs v-model="activeTab">
          <!-- 详情 + 编辑（S2） -->
          <el-tab-pane label="详情 / 编辑" name="detail">
            <el-form label-width="80px" :disabled="terminal">
              <el-form-item label="标题">
                <el-input v-model="editForm.title" maxlength="200" show-word-limit />
              </el-form-item>
              <el-form-item label="描述">
                <el-input v-model="editForm.description" type="textarea" :rows="4" />
              </el-form-item>
              <el-form-item label="类型">
                <el-select v-model="editForm.type" clearable style="width: 100%">
                  <el-option
                    v-for="i in typeItems"
                    :key="i.itemCode"
                    :value="i.itemCode"
                    :label="i.itemLabel"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="优先级">
                <el-select v-model="editForm.priority" clearable style="width: 100%">
                  <el-option
                    v-for="i in priorityItems"
                    :key="i.itemCode"
                    :value="i.itemCode"
                    :label="i.itemLabel"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="负责人">
                <el-input v-model="editForm.owner" maxlength="64" />
              </el-form-item>
              <el-form-item label="审批人">
                <el-input v-model="editForm.reviewer" maxlength="64" placeholder="approve/reject 仅审批人可执行" />
              </el-form-item>
              <el-form-item label="期望日期">
                <el-date-picker v-model="editForm.expectDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
              </el-form-item>
            </el-form>
            <div v-if="terminal" class="muted drawer__terminal">终态需求（{{ dictLabel(DICT_STATUS, detail.requirement.status) }}），字段不可编辑</div>
            <div class="drawer__form-foot">
              <el-button type="primary" :loading="saving" :disabled="saving || terminal" @click="saveEdit">
                {{ saving ? '保存中…' : '保存（v' + detail.requirement.version + '）' }}
              </el-button>
            </div>
          </el-tab-pane>

          <!-- 流转（S3） -->
          <el-tab-pane label="流转" name="transition">
            <p class="muted">当前状态 {{ dictLabel(DICT_STATUS, detail.requirement.status) }}；可用动作按状态机给出；通过/驳回仅审批人（{{ detail.requirement.reviewer ?? '未设置' }}）可见。</p>
            <el-input
              v-model="transitionRemark"
              type="textarea"
              :rows="2"
              maxlength="512"
              show-word-limit
              placeholder="流转备注（可空，≤512）"
              class="drawer__remark"
            />
            <div class="drawer__actions">
              <template v-if="visibleActions().length > 0">
                <el-button
                  v-for="d in visibleActions()"
                  :key="d.action"
                  :type="d.kind"
                  :loading="transiting === d.action"
                  :disabled="transiting !== ''"
                  @click="doTransition(d.action)"
                >
                  {{ d.label }}
                </el-button>
              </template>
              <span v-else class="muted">当前状态无可用动作</span>
            </div>
          </el-tab-pane>

          <!-- 评论（S4） -->
          <el-tab-pane :label="`评论（${comments.length}）`" name="comments">
            <div class="drawer__comment-post">
              <el-input
                v-model="commentDraft"
                type="textarea"
                :rows="2"
                maxlength="2000"
                show-word-limit
                placeholder="发表评论（作者=当前用户）"
              />
              <el-button
                type="primary"
                class="drawer__comment-btn"
                :loading="posting"
                :disabled="posting"
                @click="postComment"
              >
                {{ posting ? '发表中…' : '发表' }}
              </el-button>
            </div>
            <el-timeline class="drawer__comments">
              <el-timeline-item
                v-for="c in comments"
                :key="c.id"
                :timestamp="c.createdAt"
                type="info"
              >
                <b>{{ c.author ?? '匿名' }}</b>
                <p class="drawer__comment-content">{{ c.content }}</p>
              </el-timeline-item>
              <el-timeline-item v-if="comments.length === 0" :timestamp="''">
                <span class="muted">暂无评论</span>
              </el-timeline-item>
            </el-timeline>
          </el-tab-pane>

          <!-- 历史（S4） -->
          <el-tab-pane :label="`历史（${history.length}）`" name="history">
            <el-timeline v-if="history.length > 0">
              <el-timeline-item
                v-for="h in history"
                :key="h.id"
                :timestamp="h.createdAt"
                :type="historyMeta(h.action).type"
                :icon="historyMeta(h.action).icon"
                :hollow="h.action !== 'TRANSITION'"
              >
                <div>
                  <b>{{ historyMeta(h.action).label }}</b>
                  <template v-if="h.action === 'UPDATE' && h.field">
                    ：{{ fieldLabel(h.field) }}
                    <el-tag size="small" type="info">{{ historyValue(h.field, h.oldValue) }}</el-tag>
                    →
                    <el-tag size="small" type="success">{{ historyValue(h.field, h.newValue) }}</el-tag>
                  </template>
                  <template v-else-if="h.action === 'TRANSITION'">
                    ：
                    <el-tag size="small" type="info">{{ historyValue('status', h.oldValue) }}</el-tag>
                    →
                    <el-tag size="small" type="success">{{ historyValue('status', h.newValue) }}</el-tag>
                  </template>
                </div>
                <p v-if="h.remark" class="drawer__history-remark">备注：{{ h.remark }}</p>
                <p class="muted drawer__history-op">{{ h.operator ?? '-' }}</p>
              </el-timeline-item>
            </el-timeline>
            <p v-else class="muted">暂无历史</p>
          </el-tab-pane>
        </el-tabs>
      </template>
    </div>
  </el-drawer>

  <!-- 既有需求评审的人工中断确认 -->
  <WorkflowApprovalCard
    v-model="reviewApprovalVisible"
    :view="reviewApprovalView"
    :submitting="reviewSubmitting"
    :initial-opinion="transitionRemark"
    @decide="onReviewDecide"
  />
</template>

<style scoped>
.drawer__alert {
  margin-bottom: 12px;
}

.drawer__summary {
  margin-bottom: 12px;
  padding: var(--sp-3) var(--sp-4);
  background: var(--c-paper);
  border: 1px solid var(--c-line);
  border-radius: var(--r-lg);
}

.drawer__pending {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--sp-3);
  margin-bottom: var(--sp-4);
}

@media (max-width: 767px) {
  .drawer__pending {
    grid-template-columns: minmax(0, 1fr);
  }
}

.drawer__summary-line {
  display: flex;
  align-items: center;
  gap: 10px;
}

.drawer__code {
  font-weight: 700;
}

.drawer__meta {
  margin: 6px 0 0;
  font-size: 12px;
}

.drawer__terminal {
  margin: 4px 0 8px;
  font-size: 12px;
}

.drawer__form-foot {
  display: flex;
  justify-content: flex-end;
}

.drawer__remark {
  margin-bottom: 10px;
}

.drawer__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.drawer__comment-post {
  display: flex;
  gap: 8px;
  align-items: flex-start;
  margin-bottom: 14px;
}

.drawer__comment-btn {
  flex-shrink: 0;
}

.drawer__comments {
  margin-top: 4px;
  padding-left: 4px;
}

.drawer__comment-content {
  margin: 4px 0 0;
  white-space: pre-wrap;
  word-break: break-word;
}

.drawer__history-remark {
  margin: 4px 0 0;
}

.drawer__history-op {
  margin: 2px 0 0;
  font-size: 12px;
}
</style>
