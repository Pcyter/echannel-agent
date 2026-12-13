<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ApiError } from '../api/http'
import {
  archiveProject,
  createProject,
  getProject,
  listProjects,
  type ProjectDetail,
  type ProjectView
} from '../api/rdmp'
import { DICT_STATUS, currentUser, dictLabel, errorText, loadCoreDicts, userOptions } from '../rdmp/store'

/**
 * S5：项目管理页（U01-U04）。
 * 创建（编码 ^[A-Z0-9_-]{1,32}$ 前端校验）+ 列表（归档标签）+ 归档确认 + 详情（8 状态计数）。
 */

const rows = ref<ProjectView[]>([])
const loading = ref(false)
const listError = ref('')

async function loadList(): Promise<void> {
  loading.value = true
  listError.value = ''
  try {
    rows.value = await listProjects(userOptions())
  } catch (err) {
    rows.value = []
    listError.value = errText(err)
  } finally {
    loading.value = false
  }
}

// ---------- 创建（U01，编码规则前端校验） ----------

const PROJECT_CODE_RE = /^[A-Z0-9_-]{1,32}$/

const createVisible = ref(false)
const creating = ref(false)
const form = reactive({ projectCode: '', name: '', description: '', owner: '' })

const codeValidator = (rule: unknown, value: string, callback: (err?: Error) => void): void => {
  if (!value) {
    callback(new Error('项目编码不能为空'))
  } else if (!PROJECT_CODE_RE.test(value)) {
    callback(new Error('编码须为大写字母/数字/中划线/下划线，长度≤32'))
  } else {
    callback()
  }
}

const createFormRef = ref()
const createRules = {
  projectCode: [{ required: true, validator: codeValidator, trigger: 'blur' }],
  name: [
    { required: true, message: '项目名称不能为空', trigger: 'blur' },
    { max: 128, message: '项目名称长度≤128', trigger: 'blur' }
  ]
}

function openCreate(): void {
  form.projectCode = ''
  form.name = ''
  form.description = ''
  form.owner = currentUser() === 'anonymous' ? '' : currentUser()
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  const valid = await createFormRef.value?.validate().catch(() => false)
  if (!valid || creating.value) return
  creating.value = true
  try {
    await createProject(
      {
        projectCode: form.projectCode.trim(),
        name: form.name.trim(),
        description: form.description.trim() || undefined,
        owner: form.owner.trim() || undefined
      },
      userOptions()
    )
    createVisible.value = false
    ElMessage.success('项目已创建')
    await loadList()
  } catch (err) {
    if (err instanceof ApiError && (err.code === 1004 || err.code === 1006)) {
      ElMessage.error(errorText(err.code, err.message))
    } else {
      ElMessage.error(errText(err))
    }
  } finally {
    creating.value = false
  }
}

// ---------- 归档（U04，需确认） ----------

async function confirmArchive(row: ProjectView): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认归档项目「${row.name}（${row.projectCode}）」？归档后该项目下需求禁止流转与新建。`,
      '归档确认',
      { type: 'warning', confirmButtonText: '归档', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await archiveProject(row.id, userOptions())
    ElMessage.success('项目已归档')
    await loadList()
  } catch (err) {
    ElMessage.error(errText(err))
  }
}

// ---------- 详情（U03，含 8 状态计数） ----------

const detailVisible = ref(false)
const detail = ref<ProjectDetail | null>(null)

async function openDetail(row: ProjectView): Promise<void> {
  detail.value = null
  detailVisible.value = true
  try {
    detail.value = await getProject(row.id, userOptions())
  } catch (err) {
    ElMessage.error(errText(err))
  }
}

const detailStatusCounts = computed(() => {
  const counts = detail.value?.statusCounts ?? {}
  return Object.entries(counts).sort((a, b) => b[1] - a[1])
})

function errText(err: unknown): string {
  if (err instanceof ApiError) return errorText(err.code, err.message)
  return err instanceof Error ? err.message : String(err)
}

onMounted(() => {
  void loadCoreDicts()
  void loadList()
})
</script>

<template>
  <div class="projects-view">
    <div class="projects-view__head">
      <div>
        <h2>项目管理</h2>
        <p class="muted">创建（编码 ^[A-Z0-9_-]{1,32}$）、列表（含归档标签）、归档确认、状态计数。</p>
      </div>
      <el-button type="primary" @click="openCreate">新建项目</el-button>
    </div>

    <el-alert
      v-if="listError"
      type="warning"
      :closable="false"
      show-icon
      title="RDMP 后端暂不可用，项目列表加载失败；页面保持可用。"
      :description="listError"
      class="projects-view__alert"
    />

    <el-table v-loading="loading" :data="rows" border stripe row-class-name="projects-view__row" @row-click="openDetail">
      <el-table-column prop="projectCode" label="编码" width="150" />
      <el-table-column prop="name" label="名称" min-width="180" />
      <el-table-column prop="description" label="描述" min-width="220" show-overflow-tooltip />
      <el-table-column prop="owner" label="负责人" width="110" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag v-if="row.status === 0" type="info" effect="dark">已归档</el-tag>
          <el-tag v-else type="success" effect="plain">活跃</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createdAt" label="创建时间" width="170" />
      <el-table-column label="操作" width="110" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="danger" :disabled="row.status === 0" @click.stop="confirmArchive(row)">
            归档
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="createVisible" title="新建项目" width="520px" :close-on-click-modal="false">
      <el-form ref="createFormRef" :model="form" :rules="createRules" label-width="90px">
        <el-form-item label="项目编码" prop="projectCode">
          <el-input v-model="form.projectCode" maxlength="32" placeholder="如 ECHANNEL-APP" />
          <div class="muted projects-view__hint">大写字母/数字/中划线/下划线，长度 1-32</div>
        </el-form-item>
        <el-form-item label="项目名称" prop="name">
          <el-input v-model="form.name" maxlength="128" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="form.description" type="textarea" :rows="3" maxlength="512" />
        </el-form-item>
        <el-form-item label="负责人">
          <el-input v-model="form.owner" maxlength="64" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" :disabled="creating" @click="submitCreate">
          {{ creating ? '提交中…' : '提交' }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="项目详情" width="560px">
      <template v-if="detail">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="编码">{{ detail.projectCode }}</el-descriptions-item>
          <el-descriptions-item label="名称">{{ detail.name }}</el-descriptions-item>
          <el-descriptions-item label="负责人">{{ detail.owner ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            {{ detail.status === 0 ? '已归档' : '活跃' }}
          </el-descriptions-item>
          <el-descriptions-item label="描述" :span="2">{{ detail.description ?? '-' }}</el-descriptions-item>
        </el-descriptions>
        <h4 class="projects-view__counts-title">需求状态分布（8 状态含 0 值）</h4>
        <div class="projects-view__counts">
          <div v-for="[code, count] in detailStatusCounts" :key="code" class="projects-view__count">
            <span class="projects-view__count-num">{{ count }}</span>
            <span class="projects-view__count-label">{{ dictLabel(DICT_STATUS, code) }}</span>
          </div>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.projects-view {
  padding: 18px 24px 24px;
  max-width: 1080px;
  margin: 0 auto;
  width: 100%;
}

.projects-view__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.projects-view__head h2 {
  margin: 0 0 4px;
  font-size: 16px;
}

.projects-view__head p {
  margin: 0;
  font-size: 12px;
}

.projects-view__alert {
  margin-bottom: 12px;
}

.projects-view__row {
  cursor: pointer;
}

.projects-view__hint {
  font-size: 12px;
  line-height: 1.6;
}

.projects-view__counts-title {
  margin: 14px 0 8px;
  font-size: 13px;
}

.projects-view__counts {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.projects-view__count {
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 8px 10px;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.projects-view__count-num {
  font-weight: 700;
  font-size: 16px;
}

.projects-view__count-label {
  font-size: 12px;
  color: #7a8699;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
