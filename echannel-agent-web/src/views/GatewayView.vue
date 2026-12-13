<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { addRoute, removeRoute, updateTarget, useRoutes } from '../gateway/routes'
import { probe, startProbing, useHealth, type HealthState } from '../gateway/health'

const routes = useRoutes()
const health = useHealth()

onMounted(() => {
  startProbing()
})

const dialogVisible = ref(false)
const form = reactive({ prefix: '', target: '' })
const editing = reactive({ id: '', target: '' })
const editVisible = ref(false)

function openAdd(): void {
  form.prefix = ''
  form.target = ''
  dialogVisible.value = true
}

function submitAdd(): void {
  const err = addRoute(form.prefix, form.target)
  if (err) {
    ElMessage.error(err.message)
    return
  }
  dialogVisible.value = false
  ElMessage.success('路由已新增')
}

function openEdit(id: string, target: string): void {
  editing.id = id
  editing.target = target
  editVisible.value = true
}

function submitEdit(): void {
  const err = updateTarget(editing.id, editing.target)
  if (err) {
    ElMessage.error(err.message)
    return
  }
  editVisible.value = false
  ElMessage.success('地址已更新')
  const updated = routes.routes.find(r => r.id === editing.id)
  if (updated) void probe(updated.target)
}

async function confirmRemove(id: string, prefix: string): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除路由 ${prefix}？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  const err = removeRoute(id)
  if (err) {
    ElMessage.warning(err.message)
    return
  }
  ElMessage.success('路由已删除')
}

function healthStateOf(target: string): HealthState {
  return health[target]?.state ?? 'unknown'
}

const healthText: Record<HealthState, string> = {
  unknown: '未知',
  checking: '探测中',
  up: '在线 (UP)',
  down: '上游离线，请求可能失败'
}

const healthTagType: Record<HealthState, 'info' | 'warning' | 'success' | 'danger'> = {
  unknown: 'info',
  checking: 'warning',
  up: 'success',
  down: 'danger'
}
</script>

<template>
  <div class="gateway-view">
    <div class="gateway-view__head">
      <div>
        <h2>网关管理（技术配置）</h2>
        <p class="muted">前缀路由表：最长前缀匹配；预置路由不可删除，仅地址可修改；每 30s 探活一次。</p>
      </div>
      <el-button type="primary" @click="openAdd">新增路由</el-button>
    </div>

    <el-table :data="routes.routes" border stripe>
      <el-table-column prop="prefix" label="前缀" min-width="160" />
      <el-table-column prop="target" label="目标地址" min-width="220" />
      <el-table-column label="类型" width="90">
        <template #default="{ row }">
          <el-tag :type="row.builtin ? 'primary' : 'info'" effect="plain">
            {{ row.builtin ? '预置' : '自定义' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="探活状态" min-width="200">
        <template #default="{ row }">
          <el-tag :type="healthTagType[healthStateOf(row.target)]" effect="dark">
            {{ healthText[healthStateOf(row.target)] }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(row.id, row.target)">改地址</el-button>
          <el-button size="small" type="danger" :disabled="row.builtin" @click="confirmRemove(row.id, row.prefix)">
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" title="新增路由" width="480px">
      <el-form label-width="80px">
        <el-form-item label="前缀">
          <el-input v-model="form.prefix" placeholder="/api/rdmp/api/v2" />
        </el-form-item>
        <el-form-item label="目标地址">
          <el-input v-model="form.target" placeholder="http://localhost:8085" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitAdd">确定</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="editVisible" title="修改目标地址" width="480px">
      <el-form label-width="80px">
        <el-form-item label="目标地址">
          <el-input v-model="editing.target" placeholder="http://localhost:8084" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" @click="submitEdit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.gateway-view {
  padding: 18px 24px 24px;
  max-width: 1080px;
  margin: 0 auto;
  width: 100%;
}

.gateway-view__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.gateway-view__head h2 {
  margin: 0 0 4px;
  font-size: 16px;
}

.gateway-view__head p {
  margin: 0;
  font-size: 12px;
}
</style>
