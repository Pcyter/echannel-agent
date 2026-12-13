<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ApiError } from '../api/http'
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
  errorText,
  loadCoreDicts,
  setUser,
  userOptions
} from '../rdmp/store'
import { listProjects, type ProjectView } from '../api/rdmp'
import RequirementDrawer from './RequirementDrawer.vue'

// ---------- 字典 / 项目下拉数据 ----------

const projects = ref<ProjectView[]>([])
const projectsLoading = ref(false)
const projectsError = ref('')

async function loadProjects(): Promise<void> {
  projectsLoading.value = true
  projectsError.value = ''
  try {
    projects.value = await listProjects(userOptions())
  } catch (err) {
    projectsError.value = errText(err)
  } finally {
    projectsLoading.value = false
  }
}

const projectName = computed(() => {
  const map = new Map<number, string>()
  for (const p of projects.value) map.set(p.id, p.name)
  return (id: number) => map.get(id) ?? String(id)
})

// ---------- 统计卡片（8 状态） ----------

const stats = ref<Record<string, number>>({})
const statsError = ref('')

async function loadStats(): Promise<void> {
  statsError.value = ''
  try {
    stats.value = await requirementStats(filters.projectId ?? undefined, userOptions())
  } catch (err) {
    stats.value = {}
    statsError.value = errText(err)
  }
}

// ---------- 过滤 + 分页列表（U06 口径白名单） ----------

const filters = reactive({
  projectId: null as number | null,
  status: '',
  priority: '',
  type: '',
  keyword: ''
})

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
        projectId: filters.projectId,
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
  filters.projectId = null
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
  projectId: number | null
  title: string
  description: string
  type: string
  priority: string
  owner: string
  reviewer: string
  expectDate: string
}>({
  projectId: null,
  title: '',
  description: '',
  type: '',
  priority: '',
  owner: '',
  reviewer: '',
  expectDate: ''
})

const createFormRef = ref()
const createRules = {
  projectId: [{ required: true, message: '请选择所属项目', trigger: 'change' }],
  title: [
    { required: true, message: '标题不能为空', trigger: 'blur' },
    { max: 200, message: '标题长度≤200', trigger: 'blur' }
  ]
}

function openCreate(): void {
  createForm.projectId = filters.projectId
  createForm.title = ''
  createForm.description = ''
  createForm.type = ''
  createForm.priority = ''
  createForm.owner = currentUser() === 'anonymous' ? '' : currentUser()
  createForm.reviewer = ''
  createForm.expectDate = ''
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  const valid = await createFormRef.value?.validate().catch(() => false)
  if (!valid) return
  if (creating.value) return
  creating.value = true
  try {
    const body: CreateRequirementRequest = {
      projectId: createForm.projectId as number,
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

// ---------- 工具 ----------

function errText(err: unknown): string {
  if (err instanceof ApiError) return errorText(err.code, err.message)
  return err instanceof Error ? err.message : String(err)
}

const offline = computed(() => statsError.value !== '' || listError.value !== '' || projectsError.value !== '')

onMounted(() => {
  void loadCoreDicts()
  void loadProjects()
  void loadStats()
  void loadList()
})
</script>

<template>
  <div class="rdmp-view">
    <div class="rdmp-view__head">
      <div>
        <h2>需求管理</h2>
        <p class="muted">统计 8 状态；列表支持项目/状态/优先级/类型/关键词过滤与分页。</p>
      </div>
      <div class="rdmp-view__actions">
        <span class="muted rdmp-view__user">当前用户</span>
        <el-input v-model="userEdit" size="small" class="rdmp-view__user-input" placeholder="anonymous" />
        <el-button size="small" @click="applyUser">切换</el-button>
        <el-button type="primary" @click="openCreate">新建需求</el-button>
      </div>
    </div>

    <el-alert
      v-if="offline"
      type="warning"
      :closable="false"
      show-icon
      title="RDMP 后端暂不可用（8084 可能未启动或网关地址已改），以下数据可能为空；页面保持可用。"
      :description="[projectsError, statsError, listError].filter(Boolean).join('；')"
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
      <el-select
        v-model="filters.projectId"
        placeholder="全部项目"
        clearable
        filterable
        :loading="projectsLoading"
        class="filter-bar__item filter-bar__item--wide"
      >
        <el-option v-for="p in projects" :key="p.id" :value="p.id" :label="`${p.name}（${p.projectCode}）`" />
      </el-select>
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
      <el-table-column label="项目" min-width="120">
        <template #default="{ row }">{{ projectName(row.projectId) }}</template>
      </el-table-column>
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
        <el-form-item label="所属项目" prop="projectId">
          <el-select v-model="createForm.projectId" filterable placeholder="选择项目" style="width: 100%">
            <el-option v-for="p in projects" :key="p.id" :value="p.id" :label="`${p.name}（${p.projectCode}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="标题" prop="title">
          <el-input v-model="createForm.title" maxlength="200" show-word-limit placeholder="一句话说明需求" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="createForm.description" type="textarea" :rows="3" placeholder="详细描述（可空）" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="createForm.type" clearable placeholder="可空" style="width: 100%">
            <el-option v-for="i in dictItems(DICT_TYPE)" :key="i.itemCode" :value="i.itemCode" :label="i.itemLabel" />
          </el-select>
        </el-form-item>
        <el-form-item label="优先级">
          <el-select v-model="createForm.priority" clearable placeholder="可空" style="width: 100%">
            <el-option v-for="i in dictItems(DICT_PRIORITY)" :key="i.itemCode" :value="i.itemCode" :label="i.itemLabel" />
          </el-select>
        </el-form-item>
        <el-form-item label="负责人">
          <el-input v-model="createForm.owner" maxlength="64" placeholder="可空" />
        </el-form-item>
        <el-form-item label="审批人">
          <el-input v-model="createForm.reviewer" maxlength="64" placeholder="可空；通过/驳回仅审批人可见" />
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
