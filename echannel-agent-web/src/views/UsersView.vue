<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createUser,
  pageUsers,
  resetUserPassword,
  setUserStatus,
  updateUser,
  type UserView
} from '../api/users'
import { errorText } from '../rdmp/store'
import { getUser } from '../auth/session'

const isAdmin = getUser()?.role === 'ADMIN'

const loading = ref(false)
const users = ref<UserView[]>([])
const total = ref(0)
const error = ref('')

const query = reactive({ keyword: '', status: null as number | null, role: null as string | null })
const pagination = reactive({ page: 1, size: 20 })

const dialog = reactive({
  open: false,
  mode: 'create' as 'create' | 'edit',
  id: 0,
  version: 0,
  username: '',
  displayName: '',
  role: 'USER' as 'ADMIN' | 'USER',
  status: 1,
  password: ''
})
const saving = ref(false)

const resetDialog = reactive({ open: false, id: 0, username: '', password: '' })
const resetting = ref(false)

function validPassword(value: string): boolean {
  return value.length >= 8 && value.length <= 64 && /[A-Za-z]/.test(value) && /\d/.test(value)
}

function failMessage(err: unknown, fallback: string): string {
  const code = err && typeof err === 'object' && 'code' in err ? Number((err as { code: unknown }).code) : -1
  return errorText(code, err instanceof Error ? err.message : fallback)
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const result = await pageUsers({
      keyword: query.keyword.trim() || undefined,
      status: query.status,
      role: query.role,
      page: pagination.page,
      size: pagination.size
    })
    users.value = result.records
    total.value = result.total
  } catch (err) {
    error.value = failMessage(err, '用户列表加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  Object.assign(dialog, {
    open: true,
    mode: 'create',
    id: 0,
    version: 0,
    username: '',
    displayName: '',
    role: 'USER',
    status: 1,
    password: ''
  })
}

function openEdit(row: UserView): void {
  Object.assign(dialog, {
    open: true,
    mode: 'edit',
    id: row.id,
    version: row.version ?? 1,
    username: row.username,
    displayName: row.displayName,
    role: row.role,
    status: row.status,
    password: ''
  })
}

async function save(): Promise<void> {
  if (saving.value) return
  if (!dialog.displayName.trim()) {
    ElMessage.warning('请填写显示名')
    return
  }
  if (dialog.mode === 'create') {
    if (!/^[A-Za-z0-9_.-]{2,64}$/.test(dialog.username.trim())) {
      ElMessage.warning('登录名须为 2–64 位字母、数字、下划线、点或中划线')
      return
    }
    if (!validPassword(dialog.password)) {
      ElMessage.warning('初始密码须为 8–64 位且同时包含字母与数字')
      return
    }
  }
  saving.value = true
  try {
    if (dialog.mode === 'create') {
      await createUser({
        username: dialog.username.trim(),
        displayName: dialog.displayName.trim(),
        role: dialog.role,
        password: dialog.password
      })
      ElMessage.success('用户已创建，首次登录须修改密码')
    } else {
      await updateUser(dialog.id, {
        version: dialog.version,
        displayName: dialog.displayName.trim(),
        role: dialog.role,
        status: dialog.status
      })
      ElMessage.success('用户资料已更新')
    }
    dialog.open = false
    await load()
  } catch (err) {
    ElMessage.error(failMessage(err, '保存失败'))
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: UserView): Promise<void> {
  const next = row.status === 1 ? 0 : 1
  try {
    await ElMessageBox.confirm(
      next === 0 ? `停用后 ${row.username} 将立即退出登录，是否继续？` : `重新启用 ${row.username}？`,
      next === 0 ? '停用用户' : '启用用户',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await setUserStatus(row.id, row.version ?? 1, next)
    ElMessage.success(next === 0 ? '已停用并撤销会话' : '已启用')
    await load()
  } catch (err) {
    ElMessage.error(failMessage(err, '状态更新失败'))
  }
}

function openReset(row: UserView): void {
  Object.assign(resetDialog, { open: true, id: row.id, username: row.username, password: '' })
}

async function submitReset(): Promise<void> {
  if (resetting.value) return
  if (!validPassword(resetDialog.password)) {
    ElMessage.warning('临时密码须为 8–64 位且同时包含字母与数字')
    return
  }
  resetting.value = true
  try {
    await resetUserPassword(resetDialog.id, resetDialog.password)
    ElMessage.success('密码已重置，原会话已撤销；请通知用户首次登录改密')
    resetDialog.open = false
    await load()
  } catch (err) {
    ElMessage.error(failMessage(err, '重置密码失败'))
  } finally {
    resetting.value = false
  }
}

onMounted(() => {
  if (isAdmin) void load()
})
</script>

<template>
  <div class="rdmp-view users-view">
    <div class="rdmp-view__head">
      <div>
        <h2>用户管理</h2>
        <p class="muted">仅管理员可访问；停用与重置密码会立即撤销该用户全部会话。</p>
      </div>
      <el-button v-if="isAdmin" type="primary" @click="openCreate">新增用户</el-button>
    </div>

    <el-alert
      v-if="!isAdmin"
      type="error"
      :closable="false"
      show-icon
      title="无权限访问用户管理"
      description="仅管理员（ADMIN）可查看和操作用户列表。"
      class="rdmp-view__alert"
    />

    <template v-else>
      <el-alert
        v-if="error"
        type="warning"
        :closable="false"
        show-icon
        :title="error"
        class="rdmp-view__alert"
      />

      <div class="filter-bar">
      <el-input v-model="query.keyword" placeholder="登录名 / 显示名" clearable class="filter-bar__item" @keyup.enter="load" />
      <el-select v-model="query.role" placeholder="全部角色" clearable class="filter-bar__item">
        <el-option label="管理员" value="ADMIN" />
        <el-option label="普通用户" value="USER" />
      </el-select>
      <el-select v-model="query.status" placeholder="全部状态" clearable class="filter-bar__item">
        <el-option label="启用" :value="1" />
        <el-option label="停用" :value="0" />
      </el-select>
      <el-button type="primary" @click="pagination.page = 1; load()">查询</el-button>
    </div>

    <el-table :data="users" v-loading="loading" stripe border class="users-table">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="username" label="登录名" min-width="110" />
      <el-table-column prop="displayName" label="显示名" min-width="110" />
      <el-table-column label="角色" width="100">
        <template #default="{ row }">
          <span class="tag" :class="row.role === 'ADMIN' ? '' : 'tag--ok'">
            {{ row.role === 'ADMIN' ? '管理员' : '普通用户' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <span class="tag" :class="row.status === 1 ? 'tag--ok' : 'tag--danger'">
            {{ row.status === 1 ? '启用' : '停用' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="强制改密" width="95">
        <template #default="{ row }">{{ row.mustChangePassword ? '是' : '否' }}</template>
      </el-table-column>
      <el-table-column prop="lastLoginAt" label="最近登录" min-width="165" />
      <el-table-column prop="createdAt" label="创建时间" min-width="165" />
      <el-table-column label="操作" width="250" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="primary" @click="toggleStatus(row)">
            {{ row.status === 1 ? '停用' : '启用' }}
          </el-button>
          <el-button link type="warning" @click="openReset(row)">重置密码</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="users-pager">
      <el-pagination
        v-model:current-page="pagination.page"
        v-model:page-size="pagination.size"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @current-change="load"
        @size-change="pagination.page = 1; load()"
      />
    </div>

    <el-dialog v-model="dialog.open" :title="dialog.mode === 'create' ? '新增用户' : '编辑用户'" width="460px">
      <div class="user-form">
        <label class="user-form__field">
          <span>登录名</span>
          <el-input v-model="dialog.username" :disabled="dialog.mode === 'edit'" placeholder="2–64 位字母/数字/._-" />
        </label>
        <label class="user-form__field">
          <span>显示名</span>
          <el-input v-model="dialog.displayName" placeholder="显示名" />
        </label>
        <label class="user-form__field">
          <span>角色</span>
          <el-select v-model="dialog.role">
            <el-option label="普通用户" value="USER" />
            <el-option label="管理员" value="ADMIN" />
          </el-select>
        </label>
        <label v-if="dialog.mode === 'edit'" class="user-form__field">
          <span>状态</span>
          <el-select v-model="dialog.status">
            <el-option label="启用" :value="1" />
            <el-option label="停用" :value="0" />
          </el-select>
        </label>
        <label v-else class="user-form__field">
          <span>初始密码</span>
          <el-input v-model="dialog.password" type="password" show-password placeholder="8–64 位，含字母和数字" />
        </label>
        <p class="muted user-form__hint">
          {{ dialog.mode === 'create' ? '初始密码须为 8–64 位且同时包含字母与数字，首次登录强制修改。' : '登录名不可修改；系统将保留至少一个启用管理员。' }}
        </p>
      </div>
      <template #footer>
        <el-button @click="dialog.open = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="resetDialog.open" :title="`重置 ${resetDialog.username} 的密码`" width="420px">
      <label class="user-form__field">
        <span>临时密码</span>
        <el-input v-model="resetDialog.password" type="password" show-password placeholder="8–64 位，含字母和数字" />
      </label>
      <p class="muted user-form__hint">重置后该用户全部会话立即失效，首次登录须改密。</p>
      <template #footer>
        <el-button @click="resetDialog.open = false">取消</el-button>
        <el-button type="warning" :loading="resetting" @click="submitReset">确认重置</el-button>
      </template>
    </el-dialog>
    </template>
  </div>
</template>

<style scoped>
.users-view {
  padding: 20px 24px;
}

.users-table {
  width: 100%;
  margin-top: 14px;
}

.users-pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.user-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.user-form__field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
}

.user-form__hint {
  margin: 0;
  font-size: 12px;
}
</style>
