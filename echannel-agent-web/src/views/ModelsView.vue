<script setup lang="ts">
/**
 * 管理员「模型管理」视图：
 * - 同协议模型（智谱 GLM、Kimi、MiniMax 等）通过表单配置即可热更新生效，无需改后端代码
 * - 凭证只写不回显，列表仅展示掩码状态；保存后原子替换路由快照
 * - 与只读「运维台」隔离，请求失败如实提示，不展示编造数据
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getUser } from '../auth/session'
import {
  deleteModelEntry,
  getModelConfig,
  probeModelEntry,
  saveModelEntry,
  saveModelRouting,
  setModelEnabled,
  type ModelConfigView,
  type ModelEntryForm,
  type ModelEntryView,
  type ModelProtocol,
  type ModelRole
} from '../api/models'

const isAdmin = computed(() => getUser()?.role === 'ADMIN')
const config = ref<ModelConfigView | null>(null)
const loading = ref(false)
const error = ref('')
const busy = ref('')
const dialogOpen = ref(false)
const editing = ref(false)
const probeResult = ref<{ id: string; reachable: boolean; message: string } | null>(null)

const PROTOCOLS: { value: ModelProtocol; label: string }[] = [
  { value: 'OPENAI_COMPATIBLE', label: 'OpenAI 兼容（智谱/Kimi/MiniMax/DeepSeek 等）' },
  { value: 'ANTHROPIC_MESSAGES', label: 'Anthropic Messages（agnes/newland 等）' },
  { value: 'OLLAMA', label: 'Ollama 本地接口' }
]
const ROLES: { value: ModelRole; label: string }[] = [
  { value: 'VISION', label: '视觉理解' },
  { value: 'REASONING', label: '推理/编程' },
  { value: 'LIGHTWEIGHT', label: '轻量问答' },
  { value: 'FALLBACK', label: '故障降级' }
]

const emptyForm = (): ModelEntryForm => ({
  id: '',
  name: '',
  protocol: 'OPENAI_COMPATIBLE',
  baseUrl: 'https://open.bigmodel.cn/api/paas/v4',
  model: '',
  credential: '',
  clearCredential: false,
  authStyle: 'BEARER',
  strictOutput: false,
  supportsMultimodal: false,
  connectTimeoutMs: 3000,
  readTimeoutMs: 60000,
  roles: ['LIGHTWEIGHT'],
  enabled: true
})
const form = reactive<ModelEntryForm>(emptyForm())

const routing = reactive({
  vision: '',
  reasoning: '',
  lightweight: '',
  fallback: ''
})

const enabledEntries = computed(() =>
  (config.value?.entries ?? []).filter((entry) => entry.enabled)
)
const visionEntries = computed(() => enabledEntries.value.filter((entry) => entry.supportsMultimodal))

const protocolLabel = (protocol: ModelProtocol): string =>
  PROTOCOLS.find((p) => p.value === protocol)?.label ?? protocol

const roleLabels = (roles: ModelRole[]): string =>
  roles.map((r) => ROLES.find((item) => item.value === r)?.label ?? r).join('、')

function applyConfig(next: ModelConfigView): void {
  config.value = next
  routing.vision = next.routing.vision
  routing.reasoning = next.routing.reasoning
  routing.lightweight = next.routing.lightweight
  routing.fallback = next.routing.fallback
}

async function refresh(): Promise<void> {
  if (!isAdmin.value) return
  loading.value = true
  error.value = ''
  try {
    applyConfig(await getModelConfig())
  } catch (e) {
    config.value = null
    error.value = e instanceof Error ? e.message : '模型配置加载失败'
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editing.value = false
  Object.assign(form, emptyForm())
  dialogOpen.value = true
}

function openEdit(entry: ModelEntryView): void {
  editing.value = true
  Object.assign(form, {
    id: entry.id,
    name: entry.name,
    protocol: entry.protocol,
    baseUrl: entry.baseUrl,
    model: entry.model,
    credential: '',
    clearCredential: false,
    authStyle: entry.authStyle,
    strictOutput: entry.strictOutput,
    supportsMultimodal: entry.supportsMultimodal,
    connectTimeoutMs: entry.connectTimeoutMs,
    readTimeoutMs: entry.readTimeoutMs,
    roles: [...entry.roles],
    enabled: entry.enabled
  })
  dialogOpen.value = true
}

async function submit(): Promise<void> {
  if (!form.id.trim() || !form.name.trim() || !form.model.trim()) {
    ElMessage.warning('请填写模型标识、名称与远端模型标识')
    return
  }
  if (form.protocol !== 'OLLAMA' && !form.baseUrl.trim()) {
    ElMessage.warning('请填写模型端点')
    return
  }
  if (routing.vision && !enabledEntries.value.some((entry) => entry.id === routing.vision && entry.supportsMultimodal)) {
    ElMessage.warning('视觉角色必须选择已开启视觉能力的启用通道')
    return
  }
  busy.value = form.id
  error.value = ''
  try {
    applyConfig(await saveModelEntry({ ...form, id: form.id.trim() }))
    dialogOpen.value = false
    ElMessage.success('已保存并立即生效，无需重启服务')
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存失败'
  } finally {
    busy.value = ''
  }
}

async function toggle(entry: ModelEntryView, enabled: boolean): Promise<void> {
  busy.value = entry.id
  error.value = ''
  try {
    applyConfig(await setModelEnabled(entry.id, enabled))
    ElMessage.success(`${enabled ? '已启用' : '已停用'}：${entry.name}`)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败'
  } finally {
    busy.value = ''
  }
}

async function remove(entry: ModelEntryView): Promise<void> {
  if (!window.confirm(`确认删除模型接入「${entry.name}」？默认条目将被停用而非删除。`)) return
  busy.value = entry.id
  error.value = ''
  try {
    applyConfig(await deleteModelEntry(entry.id))
    ElMessage.success(`已删除：${entry.name}`)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '删除失败'
  } finally {
    busy.value = ''
  }
}

async function probe(entry: ModelEntryView): Promise<void> {
  busy.value = entry.id
  probeResult.value = null
  error.value = ''
  try {
    const result = await probeModelEntry(entry.id)
    probeResult.value = { id: entry.name, ...result }
  } catch (e) {
    probeResult.value = {
      id: entry.name,
      reachable: false,
      message: e instanceof Error ? e.message : '连接测试失败'
    }
  } finally {
    busy.value = ''
  }
}

async function saveRouting(): Promise<void> {
  busy.value = 'routing'
  error.value = ''
  try {
    applyConfig(await saveModelRouting({ ...routing }))
    ElMessage.success('路由角色已更新并立即生效')
  } catch (e) {
    error.value = e instanceof Error ? e.message : '路由保存失败'
  } finally {
    busy.value = ''
  }
}

onMounted(() => {
  void refresh()
})
</script>

<template>
  <div class="models-view">
    <div class="models-view__head">
      <div>
        <h2>模型管理</h2>
        <p class="muted">
          管理员可配置模型接入、路由角色与连通性测试；同协议新模型（智谱/Kimi/MiniMax 等）只需填写配置即可热更新生效。
        </p>
      </div>
      <div class="models-view__actions">
        <span
          class="status-pill"
          :class="{ 'status-pill--ok': config?.routing.applied, 'status-pill--error': !!error }"
        >
          <span class="status-pill__dot" aria-hidden="true" />
          {{ error ? '接口暂不可达' : config?.routing.applied ? '路由已生效' : '检查中' }}
        </span>
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
        <el-button v-if="isAdmin" size="small" type="primary" @click="openCreate">新增模型接入</el-button>
      </div>
    </div>

    <el-alert
      v-if="!isAdmin"
      type="error"
      :closable="false"
      show-icon
      title="无权限访问模型管理"
      description="仅管理员可查看与维护模型接入配置。"
    />
    <el-alert
      v-else-if="error"
      type="warning"
      :closable="false"
      show-icon
      title="模型配置接口暂不可达"
      :description="error"
    />

    <template v-if="isAdmin && config">
      <el-alert
        v-if="probeResult"
        :type="probeResult.reachable ? 'success' : 'error'"
        show-icon
        :title="`连通性测试：${probeResult.id} — ${probeResult.reachable ? '可达' : '失败'}`"
        :description="probeResult.message"
        class="models-view__alert"
        @close="probeResult = null"
      />

      <div class="models-view__block">
        <div class="models-view__block-head">
          <h3>模型接入清单</h3>
          <p class="muted">共 {{ config.entries.length }} 条；凭证只写不回显，请使用 `${ENV_VAR}` 引用环境变量避免明文落盘。</p>
        </div>
        <el-table v-loading="loading" :data="config.entries" border stripe empty-text="暂无模型接入配置">
          <el-table-column prop="name" label="名称" width="150" />
          <el-table-column prop="id" label="标识" width="130" />
          <el-table-column label="协议" width="240">
            <template #default="{ row }">{{ protocolLabel(row.protocol as ModelProtocol) }}</template>
          </el-table-column>
          <el-table-column label="远端模型 / 端点" min-width="240">
            <template #default="{ row }">
              <div>{{ row.model }}</div>
              <div class="muted models-view__mono">{{ row.baseUrl }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="credentialStatus" label="凭证" width="160" />
          <el-table-column label="路由角色" width="180">
            <template #default="{ row }">{{ roleLabels(row.roles as ModelRole[]) || '—' }}</template>
          </el-table-column>
          <el-table-column label="视觉" width="70">
            <template #default="{ row }">
              <el-tag v-if="row.supportsMultimodal" type="success" size="small">支持</el-tag>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="启用" width="80">
            <template #default="{ row }">
              <el-switch
                :model-value="row.enabled"
                :loading="busy === row.id"
                @change="(value: boolean) => toggle(row as ModelEntryView, value)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="200" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openEdit(row as ModelEntryView)">编辑</el-button>
              <el-button link type="primary" size="small" :loading="busy === row.id" @click="probe(row as ModelEntryView)">测试</el-button>
              <el-button link type="danger" size="small" :loading="busy === row.id" @click="remove(row as ModelEntryView)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div class="models-view__block">
        <div class="models-view__block-head">
          <h3>路由角色映射</h3>
          <p class="muted">
            含图请求 → 视觉角色；工具调用/复杂推理 → 推理角色；其余纯文本 → 轻量角色；首选失败时有界降级一次。
          </p>
        </div>
        <div class="models-view__routing">
          <label>视觉理解
            <el-select v-model="routing.vision" clearable placeholder="选择支持视觉的通道">
              <el-option v-for="e in visionEntries" :key="e.id" :label="e.name" :value="e.id" />
            </el-select>
          </label>
          <label>推理 / 编程
            <el-select v-model="routing.reasoning" clearable placeholder="选择通道">
              <el-option v-for="e in enabledEntries" :key="e.id" :label="e.name" :value="e.id" />
            </el-select>
          </label>
          <label>轻量问答
            <el-select v-model="routing.lightweight" clearable placeholder="选择通道">
              <el-option v-for="e in enabledEntries" :key="e.id" :label="e.name" :value="e.id" />
            </el-select>
          </label>
          <label>故障降级
            <el-select v-model="routing.fallback" clearable placeholder="选择通道">
              <el-option v-for="e in enabledEntries" :key="e.id" :label="e.name" :value="e.id" />
            </el-select>
          </label>
          <el-button type="primary" :loading="busy === 'routing'" @click="saveRouting">保存路由</el-button>
        </div>
      </div>
    </template>

    <el-dialog v-model="dialogOpen" :title="editing ? '编辑模型接入' : '新增模型接入'" width="640px">
      <el-form label-width="130px" class="models-view__form">
        <el-form-item label="模型标识" required><el-input v-model="form.id" :disabled="editing" placeholder="如 kimi / minimax" /></el-form-item>
        <el-form-item label="显示名称" required><el-input v-model="form.name" placeholder="如 Kimi K2" /></el-form-item>
        <el-form-item label="协议" required>
          <el-select v-model="form.protocol">
            <el-option v-for="p in PROTOCOLS" :key="p.value" :label="p.label" :value="p.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="服务端点"><el-input v-model="form.baseUrl" placeholder="https://api.moonshot.cn/v1" /></el-form-item>
        <el-form-item label="远端模型标识" required><el-input v-model="form.model" placeholder="kimi-k2 / glm-4.7-flash" /></el-form-item>
        <el-form-item label="凭证">
          <el-input v-model="form.credential" type="password" show-password :disabled="form.clearCredential"
                    :placeholder="editing ? '留空表示保留原凭证' : '建议填 ${ENV_VAR}，如 ${ZHIPU_API_KEY}'" />
          <el-checkbox v-if="editing" v-model="form.clearCredential">清除已保存凭证</el-checkbox>
        </el-form-item>
        <el-form-item label="鉴权方式">
          <el-select v-model="form.authStyle">
            <el-option label="Bearer Token" value="BEARER" />
            <el-option label="x-api-key" value="X_API_KEY" />
          </el-select>
        </el-form-item>
        <el-form-item label="连接/读取超时(ms)">
          <div class="models-view__timeouts">
            <el-input-number v-model="form.connectTimeoutMs" :min="100" :step="500" />
            <el-input-number v-model="form.readTimeoutMs" :min="1000" :step="5000" />
          </div>
        </el-form-item>
        <el-form-item label="路由角色">
          <el-select v-model="form.roles" multiple>
            <el-option v-for="r in ROLES" :key="r.value" :label="r.label" :value="r.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="视觉能力"><el-switch v-model="form.supportsMultimodal" /></el-form-item>
        <el-form-item label="严格输出"><el-switch v-model="form.strictOutput" /></el-form-item>
        <el-form-item label="启用"><el-switch v-model="form.enabled" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="!!busy" @click="submit">保存并立即生效</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.models-view { padding: 20px 24px; display: flex; flex-direction: column; gap: 18px; }
.models-view__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; flex-wrap: wrap; }
.models-view__head h2 { margin: 0 0 6px; font-size: 20px; }
.models-view__actions { display: flex; align-items: center; gap: 10px; }
.models-view__block { background: var(--c-surface); border: 1px solid var(--c-line); border-radius: var(--r-lg); padding: 16px; }
.models-view__block-head { margin-bottom: 12px; }
.models-view__block-head h3 { margin: 0 0 4px; font-size: 15px; }
.models-view__block-head p { margin: 0; font-size: 12px; }
.models-view__mono { font-size: 11px; word-break: break-all; }
.models-view__routing { display: flex; align-items: flex-end; gap: 12px; flex-wrap: wrap; }
.models-view__routing label { display: flex; flex-direction: column; gap: 6px; font-size: 12px; min-width: 160px; }
.models-view__form .el-input, .models-view__form .el-select { width: 100%; }
.models-view__timeouts { display: flex; gap: 12px; }
.status-pill { display: inline-flex; align-items: center; gap: 7px; font-size: 12px; padding: 4px 10px; border-radius: 999px; background: var(--c-paper); }
.status-pill__dot { width: 7px; height: 7px; border-radius: 50%; background: var(--c-mute); }
.status-pill--ok .status-pill__dot { background: #2e9f6b; }
.status-pill--error .status-pill__dot { background: #d4554a; }
</style>
