<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createRequirement,
  pageRequirements,
  requirementStats,
  type CreateRequirementRequest,
  type RequirementView
} from '../api/rdmp'
import {
  DICT_PRIORITY,
  DICT_STATUS,
  DICT_TYPE,
  STATUS_CODES,
  currentUser,
  dictItems,
  dictLabel,
  loadCoreDicts,
  setUser,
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
import RequirementDrawer from './RequirementDrawer.vue'
import WorkflowApprovalCard from '../components/WorkflowApprovalCard.vue'
import ApprovalsPanel from '../components/ApprovalsPanel.vue'

// ---------- 统计卡片（8 状态，全局口径） ----------

const stats = ref<Record<string, number>>({})
const statsError = ref('')

async function loadStats(): Promise<void> {
  statsError.value = ''
  try {
    stats.value = await requirementStats(userOptions())
  } catch (err) {
    stats.value = {}
    statsError.value = errText(err)
  }
}

// ---------- 过滤 + 分页列表（U06 口径白名单） ----------

const filters = reactive({ status: '', priority: '', type: '', keyword: '' })
const page = reactive({ number: 1, size: 20 })
const rows = ref<RequirementView[]>([])
const total = ref(0)
const listLoading = ref(false)
const listError = ref('')

async function loadList(): Promise<void> {
  listLoading.value = true
  listError.value = ''
  try {
    const result = await pageRequirements(
      {
        status: filters.status || undefined,
        priority: filters.priority || undefined,
        type: filters.type || undefined,
        keyword: filters.keyword.trim() || undefined,
        page: page.number,
        size: page.size
      },
      userOptions()
    )
    rows.value = result.records
    total.value = result.total
  } catch (err) {
    rows.value = []
    total.value = 0
    listError.value = errText(err)
  } finally {
    listLoading.value = false
  }
}

function search(): void {
  page.number = 1
  void loadList()
  void loadStats()
}

function resetFilters(): void {
  filters.status = ''
  filters.priority = ''
  filters.type = ''
  filters.keyword = ''
  search()
}

function onPageChange(p: number): void {
  page.number = p
  void loadList()
}

function onSizeChange(s: number): void {
  page.size = s
  page.number = 1
  void loadList()
}

// ---------- 新建弹层（提交置灰防重） ----------

const createVisible = ref(false)
const creating = ref(false)
const createForm = reactive<{
  title: string
  description: string
  type: string
  priority: string
  owner: string
  reviewer: string
  expectDate: string
}>({
  title: '',
  description: '',
  type: '',
  priority: '',
  owner: '',
  reviewer: '',
  expectDate: ''
})

const createFormRef = ref()
/** 新建校验：写入口走工作流时审批人必填（服务端会拒绝空审批人）；直连数据面时保持原行为。 */
const createRules = computed(() => ({
  title: [
    { required: true, message: '标题不能为空', trigger: 'blur' },
    { max: 200, message: '标题长度≤200', trigger: 'blur' }
  ],
  description: [
    { required: true, message: '需求描述不能为空', trigger: 'blur' },
    { max: 2000, message: '需求描述长度≤2000', trigger: 'blur' }
  ],
  type: [
    { required: true, message: '类型不能为空', trigger: 'blur' }
  ],
  priority: [
    { required: true, message: '优先级不能为空', trigger: 'blur' }
  ],
  reviewer: [
    { required: true, message: '审批人不能为空', trigger: 'blur' }
  ],
  ...(WORKFLOW_WRITE_ENABLED
    ? { reviewer: [{ required: true, message: '审批人不能为空', trigger: 'blur' }] }
    : {})
}))

function openCreate(): void {
  createForm.title = ''
  createForm.description = ''
  createForm.type = ''
  createForm.priority = ''
  createForm.owner = currentUser() === 'anonymous' ? '' : currentUser()
  // 走工作流时审批人缺省取当前操作人：服务端拒绝空审批人，且审批人登记后本人可批
  createForm.reviewer = WORKFLOW_WRITE_ENABLED && currentUser() !== 'anonymous' ? currentUser() : ''
  createForm.expectDate = ''
  createVisible.value = true
}

// ---------- 工作流中断确认（新建 / 既有评审共用） ----------

const approvalVisible = ref(false)
const approvalView = ref<WorkflowView | null>(null)
const approvalSubmitting = ref(false)
let approvalIntent = ''

/** 按流程状态分支处理（design D7）：服务端已做脱敏，前端不再包一层文案。 */
function handleWorkflowView(
  view: WorkflowView,
  intent: string,
  onAwaitingApproval?: () => void
): void {
  switch (view.status) {
    case 'AWAITING_APPROVAL':
      onAwaitingApproval?.()
      approvalIntent = intent
      approvalView.value = view
      approvalVisible.value = true
      return
    case 'NEEDS_INPUT':
      ElMessage.warning(`仍需补充：${view.missingFields.join('、') || '必填信息'}`)
      return
    case 'PERSISTED':
      releaseWorkflowId(intent)
      approvalVisible.value = false
      approvalView.value = null
      ElMessage.success(`需求已写入：${view.requirementId || view.targetReqCode || '已落库'}`)
      void loadList()
      void loadStats()
      return
    case 'REJECTED':
      releaseWorkflowId(intent)
      approvalVisible.value = false
      approvalView.value = null
      ElMessage.info('已驳回，本次未写入需求')
      void loadList()
      void loadStats()
      return
    case 'FAILED':
      ElMessage.error(view.failure || '流程未完成，请稍后重试')
      return
    default:
      ElMessage.warning(view.failure || `流程状态：${view.status}`)
  }
}

async function submitCreate(): Promise<void> {
  const valid = await createFormRef.value?.validate().catch(() => false)
  if (!valid) return
  if (creating.value) return
  if (WORKFLOW_WRITE_ENABLED) {
    await submitCreateViaWorkflow()
    return
  }
  creating.value = true
  try {
    const body: CreateRequirementRequest = {
      title: createForm.title.trim(),
      description: createForm.description.trim() || undefined,
      type: createForm.type || undefined,
      priority: createForm.priority || undefined,
      owner: createForm.owner.trim() || undefined,
      reviewer: createForm.reviewer.trim() || undefined,
      expectDate: createForm.expectDate || undefined
    }
    const created = await createRequirement(body, userOptions())
    createVisible.value = false
    ElMessage.success(`需求已创建：${created.reqCode}`)
    await Promise.all([loadList(), loadStats()])
  } catch (err) {
    ElMessage.error(errText(err))
  } finally {
    creating.value = false
  }
}

/** 新建走审批工作流：提交只到中断点，批准后才写需求。 */
async function submitCreateViaWorkflow(): Promise<void> {
  creating.value = true
  const intent = `create:${currentUser()}:${createForm.title.trim()}`
  try {
    const view = await submitWorkflow(
      {
        workflowId: workflowIdFor(intent),
        title: createForm.title.trim(),
        description: createForm.description.trim() || undefined,
        priority: createForm.priority || undefined,
        reviewer: createForm.reviewer.trim() || undefined
      },
      { userId: currentUser(), timeoutMs: 120_000 }
    )
    // 超时或断线时沿用同一流程标识重提，命中既有检查点，不产生第二次写入
    handleWorkflowView(view, intent, () => {
      createVisible.value = false
    })
  } catch (err) {
    ElMessage.error(errText(err))
  } finally {
    creating.value = false
  }
}

/** 中断卡决策：批准/修改后落库，驳回不写入。 */
async function onApprovalDecide(payload: {
  decision: 'APPROVE' | 'MODIFY' | 'REJECT'
  opinion: string
}): Promise<void> {
  const view = approvalView.value
  if (!view || approvalSubmitting.value) return
  approvalSubmitting.value = true
  try {
    const result = await decideWorkflow(
      view.workflowId,
      { decision: payload.decision, opinion: payload.opinion },
      { userId: currentUser(), timeoutMs: 120_000 }
    )
    if (result.status === 'AWAITING_APPROVAL') {
      // 决策未被接受（身份不符、驳回意见为空等）：留在卡片上如实说明原因
      approvalView.value = result
      ElMessage.error(result.failure || '决策未被接受，请检查后重试')
      return
    }
    handleWorkflowView(result, approvalIntent)
  } catch (err) {
    ElMessage.error(errText(err))
  } finally {
    approvalSubmitting.value = false
  }
}

// ---------- 详情抽屉 ----------

const drawerVisible = ref(false)
const drawerId = ref<number | null>(null)

function openDetail(row: RequirementView): void {
  drawerId.value = row.id
  drawerVisible.value = true
}

function onDrawerChanged(): void {
  void loadList()
  void loadStats()
}

// ---------- 当前用户（审批/评论身份） ----------

const userEdit = ref(currentUser())
function applyUser(): void {
  setUser(userEdit.value)
  userEdit.value = currentUser()
  ElMessage.success(`当前用户：${currentUser()}`)
}

// ---------- 页面可用性 ----------

const offline = computed(() => statsError.value !== '' || listError.value !== '')

onMounted(() => {
  void loadCoreDicts()
  void loadStats()
  void loadList()
})
</script>

<template>
  <div class="rdmp-view">
    <div class="rdmp-view__head">
      <div>
        <h2>需求管理</h2>
        <p class="muted">统计 8 状态（全局口径）；列表支持状态/优先级/类型/关键词过滤与分页。</p>
      </div>
      <div class="rdmp-view__actions">
        <span class="muted rdmp-view__user">当前用户</span>
        <el-input v-model="userEdit" size="small" class="rdmp-view__user-input" placeholder="anonymous" />
        <el-button size="small" @click="applyUser">切换</el-button>
        <ApprovalsPanel />
        <el-button type="primary" @click="openCreate">新建需求</el-button>
      </div>
    </div>

    <el-alert
      v-if="offline"
      type="warning"
      :closable="false"
      show-icon
      title="RDMP 后端暂不可用（8084 可能未启动或网关地址已改），以下数据可能为空；页面保持可用。"
      :description="[statsError, listError].filter(Boolean).join('；')"
      class="rdmp-view__alert"
    />

    <!-- S1：统计卡片（8 状态，字典翻译，缺失回退 code） -->
    <div class="stat-cards">
      <div v-for="code in STATUS_CODES" :key="code" class="stat-card">
        <span class="stat-card__count">{{ stats[code] ?? 0 }}</span>
        <span class="stat-card__label">{{ dictLabel(DICT_STATUS, code) }}</span>
      </div>
    </div>

    <!-- 过滤栏 -->
    <div class="filter-bar">
      <el-select v-model="filters.status" placeholder="全部状态" clearable class="filter-bar__item">
        <el-option v-for="i in dictItems(DICT_STATUS)" :key="i.itemCode" :value="i.itemCode" :label="i.itemLabel" />
      </el-select>
      <el-select v-model="filters.priority" placeholder="全部优先级" clearable class="filter-bar__item">
        <el-option v-for="i in dictItems(DICT_PRIORITY)" :key="i.itemCode" :value="i.itemCode" :label="i.itemLabel" />
      </el-select>
      <el-select v-model="filters.type" placeholder="全部类型" clearable class="filter-bar__item">
        <el-option v-for="i in dictItems(DICT_TYPE)" :key="i.itemCode" :value="i.itemCode" :label="i.itemLabel" />
      </el-select>
      <el-input
        v-model="filters.keyword"
        placeholder="关键词（标题/编码）"
        clearable
        class="filter-bar__item filter-bar__item--wide"
        @keyup.enter="search"
      />
      <el-button type="primary" @click="search">查询</el-button>
      <el-button @click="resetFilters">重置</el-button>
    </div>

    <el-table
      v-loading="listLoading"
      :data="rows"
      border
      stripe
      class="rdmp-table"
      @row-click="openDetail"
      row-class-name="rdmp-table__row"
    >
      <el-table-column prop="reqCode" label="编码" width="130" />
      <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag>{{ dictLabel(DICT_STATUS, row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="优先级" width="90">
        <template #default="{ row }">{{ dictLabel(DICT_PRIORITY, row.priority) }}</template>
      </el-table-column>
      <el-table-column label="类型" width="100">
        <template #default="{ row }">{{ dictLabel(DICT_TYPE, row.type) }}</template>
      </el-table-column>
      <el-table-column prop="owner" label="负责人" width="90" />
      <el-table-column prop="reviewer" label="审批人" width="90" />
      <el-table-column prop="expectDate" label="期望日期" width="110" />
      <el-table-column prop="updatedAt" label="更新时间" width="170" />
    </el-table>

    <div class="pager">
      <el-pagination
        background
        layout="total, sizes, prev, pager, next, jumper"
        :total="total"
        :current-page="page.number"
        :page-size="page.size"
        :page-sizes="[10, 20, 50, 100]"
        @current-change="onPageChange"
        @size-change="onSizeChange"
      />
    </div>

    <!-- S1：新建弹层（提交置灰防重） -->
    <el-dialog v-model="createVisible" title="新建需求" width="640px" :close-on-click-modal="false">
      <el-form ref="createFormRef" :model="createForm" :rules="createRules" label-width="90px">
        <el-form-item label="标题" prop="title">
          <el-input v-model="createForm.title" maxlength="200" show-word-limit placeholder="一句话说明需求" />
        </el-form-item>
        <el-form-item label="描述" prop="description">
          <el-input v-model="createForm.description" type="textarea" :rows="3" placeholder="详细描述" />
        </el-form-item>
        <el-form-item label="类型" prop="type">
          <el-select v-model="createForm.type" clearable placeholder="选择类型" style="width: 100%">
            <el-option v-for="i in dictItems(DICT_TYPE)" :key="i.itemCode" :value="i.itemCode" :label="i.itemLabel" />
          </el-select>
        </el-form-item>
        <el-form-item label="优先级" prop="priority">
          <el-select v-model="createForm.priority" clearable placeholder="选择优先级" style="width: 100%">
            <el-option v-for="i in dictItems(DICT_PRIORITY)" :key="i.itemCode" :value="i.itemCode" :label="i.itemLabel" />
          </el-select>
        </el-form-item>
        <el-form-item label="负责人">
          <el-input v-model="createForm.owner" maxlength="64" placeholder="选择负责人" />
        </el-form-item>
        <el-form-item label="审批人" prop="reviewer" :required="WORKFLOW_WRITE_ENABLED">
          <el-input v-model="createForm.reviewer" maxlength="64" placeholder="写入口走工作流时必填；通过/驳回仅审批人可见" />
        </el-form-item>
        <el-form-item label="期望日期">
          <el-date-picker v-model="createForm.expectDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" :disabled="creating" @click="submitCreate">
          {{ creating ? '提交中…' : '提交' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- S2-S4：详情抽屉 -->
    <RequirementDrawer v-model="drawerVisible" :req-id="drawerId" @changed="onDrawerChanged" />

    <!-- 工作流人工中断确认（新建与既有评审共用） -->
    <WorkflowApprovalCard
      v-model="approvalVisible"
      :view="approvalView"
      :submitting="approvalSubmitting"
      @decide="onApprovalDecide"
    />
  </div>
</template>

<style scoped>
.rdmp-view {
  padding: 18px 24px 24px;
  max-width: 1280px;
  margin: 0 auto;
  width: 100%;
}

.rdmp-view__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.rdmp-view__head h2 {
  margin: 0 0 4px;
  font-size: 16px;
}

.rdmp-view__head p {
  margin: 0;
  font-size: 12px;
}

.rdmp-view__actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
}

.rdmp-view__user {
  font-size: 12px;
}

.rdmp-view__user-input {
  width: 140px;
}

.rdmp-view__alert {
  margin-bottom: 12px;
}

.stat-cards {
  display: grid;
  grid-template-columns: repeat(8, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 14px;
}

.stat-card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.stat-card__count {
  font-size: 20px;
  font-weight: 700;
}

.stat-card__label {
  font-size: 12px;
  color: #7a8699;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.filter-bar__item {
  width: 140px;
}

.filter-bar__item--wide {
  width: 200px;
}

.rdmp-table :deep(.rdmp-table__row) {
  cursor: pointer;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

@media (max-width: 1100px) {
  .stat-cards {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }
}
</style>
