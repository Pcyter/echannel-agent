<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { pageRequirements, requirementStats, type RequirementView } from '../api/rdmp'
import {
  DICT_PRIORITY,
  DICT_STATUS,
  DICT_TYPE,
  STATUS_CODES,
  dictItems,
  dictLabel,
  loadCoreDicts,
  userOptions
} from '../rdmp/store'
import { errText } from '../rdmp/errors'
import { WORKFLOW_WRITE_ENABLED } from '../api/graphWorkflow'
import { useRequirementCreate } from '../rdmp/useRequirementCreate'
import RequirementDrawer from './RequirementDrawer.vue'
import PendingBlock from '../components/PendingBlock.vue'
import WorkflowApprovalCard from '../components/WorkflowApprovalCard.vue'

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

function quickStatus(code: string): void {
  filters.status = code
  search()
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

// ---------- 新建弹层（逻辑与首页共用 composable） ----------

const {
  createVisible,
  creating,
  createForm,
  createFormRef,
  createRules,
  openCreate,
  submitCreate,
  approvalVisible,
  approvalView,
  approvalSubmitting,
  onApprovalDecide
} = useRequirementCreate({
  onChanged: () => Promise.all([loadList(), loadStats()])
})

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

    <div class="status-tabs" role="tablist" aria-label="按状态快速筛选">
      <button
        type="button"
        class="status-tabs__item"
        :class="{ 'status-tabs__item--active': !filters.status }"
        @click="quickStatus('')"
      >
        全部
      </button>
      <button
        v-for="code in STATUS_CODES"
        :key="code"
        type="button"
        class="status-tabs__item"
        :class="{ 'status-tabs__item--active': filters.status === code }"
        @click="quickStatus(code)"
      >
        {{ dictLabel(DICT_STATUS, code) }}
      </button>
    </div>

    <div class="pending-row">
      <PendingBlock title="待我处理" hint="智能页签计数待接口接入" />
      <PendingBlock title="验收标准清单" hint="结构化验收标准待接口接入" />
      <PendingBlock title="AI 评审预检" hint="评审冲突预检待接口接入" />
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
      class="rdmp-table"
      @row-click="openDetail"
      row-class-name="rdmp-table__row"
    >
      <el-table-column label="需求" min-width="560">
        <template #default="{ row }">
          <div class="req-row">
            <div class="req-row__top">
              <div class="req-row__identity">
                <span class="req-row__title">{{ row.title }}</span>
                <span class="req-row__code">{{ row.reqCode }}</span>
              </div>
              <div class="req-row__tags">
                <el-tag size="small">{{ dictLabel(DICT_STATUS, row.status) }}</el-tag>
                <span class="req-row__priority">{{ dictLabel(DICT_PRIORITY, row.priority) }}</span>
              </div>
            </div>
            <div class="req-row__meta muted">
              <span>{{ dictLabel(DICT_TYPE, row.type) }}</span>
              <span>负责人 {{ row.owner ?? '-' }}</span>
              <span>审批人 {{ row.reviewer ?? '-' }}</span>
              <span>期望 {{ row.expectDate ?? '-' }}</span>
              <span>更新 {{ row.updatedAt }}</span>
            </div>
          </div>
        </template>
      </el-table-column>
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
    <el-dialog v-model="createVisible" title="新建需求" width="min(560px, 92vw)" :close-on-click-modal="false">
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
  background: var(--c-surface);
  border: 1px solid var(--c-line);
  border-radius: var(--r-md);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  box-shadow: var(--shadow-card);
}

.stat-card__count {
  font-size: var(--fs-20);
  font-weight: 700;
  color: var(--c-ink);
}

.stat-card__label {
  font-size: var(--fs-12);
  color: var(--c-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.status-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}

.status-tabs__item {
  border: 1px solid var(--c-line);
  background: var(--c-surface);
  color: var(--c-ink-2);
  border-radius: var(--r-pill);
  height: 32px;
  padding: 0 var(--sp-3);
  font-size: var(--fs-12);
}

.status-tabs__item--active {
  background: var(--c-ink);
  border-color: var(--c-ink);
  color: var(--c-surface);
}

.pending-row {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-3);
  margin-bottom: var(--sp-3);
}

.req-row {
  padding: var(--sp-2) 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.req-row__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  min-width: 0;
}

.req-row__identity {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  min-width: 0;
}

.req-row__title {
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.req-row__code {
  font-family: var(--font-mono);
  font-size: var(--fs-11);
  color: var(--c-ink-3);
  flex: none;
}

.req-row__tags {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex: none;
}

.req-row__priority {
  font-size: var(--fs-11);
  color: var(--c-amber-text);
  background: var(--c-amber-soft);
  border-radius: var(--r-pill);
  padding: 1px 8px;
}

.req-row__meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-4);
  font-size: var(--fs-11);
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

  .pending-row {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 767px) {
  .rdmp-view {
    padding: 12px 14px 18px;
  }

  .stat-cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .req-row__top {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
