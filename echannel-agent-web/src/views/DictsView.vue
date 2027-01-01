<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ApiError } from '../api/http'
import PendingBlock from '../components/PendingBlock.vue'
import {
  createDictItem,
  deleteDictItem,
  listDictItems,
  listDictTypes,
  updateDictItem,
  type DictItemView,
  type DictTypeView
} from '../api/rdmp'
import { errorText, userOptions } from '../rdmp/store'
import { errText } from '../rdmp/errors'

/**
 * S6：字典管理页（O01-O05，H01-H05）。
 * 类型 tab/下拉 + 项表格（code 只读，label/sort/color/status/remark 可编辑带 version）+ 新增/编辑对话框 + 删除（1009 经 ElMessage 展示）。
 */

const types = ref<DictTypeView[]>([])
const activeType = ref('')
const typesError = ref('')

async function loadTypes(): Promise<void> {
  typesError.value = ''
  try {
    types.value = await listDictTypes(userOptions())
    if (types.value.length > 0 && !types.value.some(t => t.dictType === activeType.value)) {
      activeType.value = types.value[0].dictType
    }
  } catch (err) {
    types.value = []
    typesError.value = errText(err)
  }
}

const items = ref<DictItemView[]>([])
const itemsLoading = ref(false)
const itemsError = ref('')

async function loadItems(): Promise<void> {
  if (!activeType.value) return
  itemsLoading.value = true
  itemsError.value = ''
  try {
    items.value = await listDictItems(activeType.value, userOptions())
  } catch (err) {
    items.value = []
    itemsError.value = errText(err)
  } finally {
    itemsLoading.value = false
  }
}

watch(activeType, () => {
  void loadItems()
})

const activeTypeName = computed(() => types.value.find(t => t.dictType === activeType.value)?.name ?? activeType.value)

// ---------- 新增 / 编辑对话框（code 编辑时只读） ----------

interface ItemForm {
  id: number | null
  itemCode: string
  itemLabel: string
  sort: number | null
  color: string
  remark: string
  status: number
  version: number
}

const dialogVisible = ref(false)
const saving = ref(false)
const form = reactive<ItemForm>({
  id: null,
  itemCode: '',
  itemLabel: '',
  sort: null,
  color: '',
  remark: '',
  status: 1,
  version: 0
})

const ITEM_CODE_RE = /^[A-Za-z0-9_-]{1,32}$/

const formRef = ref()
const formRules = {
  itemCode: [
    {
      required: true,
      validator: (_rule: unknown, value: string, callback: (err?: Error) => void): void => {
        if (!value) callback(new Error('编码不能为空'))
        else if (!ITEM_CODE_RE.test(value)) callback(new Error('编码须为字母/数字/中划线/下划线，长度≤32'))
        else callback()
      },
      trigger: 'blur'
    }
  ],
  itemLabel: [
    { required: true, message: '标签不能为空', trigger: 'blur' },
    { max: 128, message: '标签长度≤128', trigger: 'blur' }
  ]
}

function openCreate(): void {
  form.id = null
  form.itemCode = ''
  form.itemLabel = ''
  form.sort = items.value.length + 1
  form.color = ''
  form.remark = ''
  form.status = 1
  form.version = 0
  dialogVisible.value = true
}

function openEdit(row: DictItemView): void {
  form.id = row.id
  form.itemCode = row.itemCode
  form.itemLabel = row.itemLabel
  form.sort = row.sort
  form.color = row.color ?? ''
  form.remark = row.remark ?? ''
  form.status = row.status ?? 1
  form.version = row.version
  dialogVisible.value = true
}

async function submitForm(): Promise<void> {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid || saving.value) return
  saving.value = true
  try {
    if (form.id == null) {
      await createDictItem(
        {
          dictType: activeType.value,
          itemCode: form.itemCode.trim(),
          itemLabel: form.itemLabel.trim(),
          sort: form.sort ?? undefined,
          color: form.color.trim() || undefined,
          remark: form.remark.trim() || undefined
        },
        userOptions()
      )
      ElMessage.success('字典项已新增')
    } else {
      await updateDictItem(
        form.id,
        {
          version: form.version,
          itemLabel: form.itemLabel.trim(),
          sort: form.sort ?? undefined,
          color: form.color.trim() || undefined,
          status: form.status,
          remark: form.remark.trim() || undefined
        },
        userOptions()
      )
      ElMessage.success('字典项已保存')
    }
    dialogVisible.value = false
    await loadItems()
  } catch (err) {
    if (err instanceof ApiError && (err.code === 1005 || err.code === 1009 || err.code === 1010)) {
      ElMessage.error(errorText(err.code, err.message))
      if (err.code === 1005) {
        dialogVisible.value = false
        await loadItems()
      }
    } else {
      ElMessage.error(errText(err))
    }
  } finally {
    saving.value = false
  }
}

// ---------- 删除（O05，被引用 1009） ----------

async function confirmRemove(row: DictItemView): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认删除字典项「${row.itemLabel}（${row.itemCode}）」？被需求引用时将失败。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await deleteDictItem(row.id, userOptions())
    ElMessage.success('字典项已删除')
    await loadItems()
  } catch (err) {
    // 1009：被引用不可删——直接展示后端 message（如该编码被 N 条需求引用）
    ElMessage.error(err instanceof ApiError ? errorText(err.code, err.message) : errText(err))
  }
}

onMounted(() => {
  void loadTypes()
})
</script>

<template>
  <div class="dicts-view">
    <div class="dicts-view__head">
      <div>
        <h2>字典管理</h2>
        <p class="muted">类型切换、项 CRUD；code 稳定不可改（BR-13）；停用即从翻译下拉中隐藏（后端只回启用项）。</p>
      </div>
      <el-button type="primary" :disabled="!activeType" @click="openCreate">新增字典项</el-button>
    </div>

    <el-alert
      v-if="typesError"
      type="warning"
      :closable="false"
      show-icon
      title="RDMP 后端暂不可用，字典类型加载失败；页面保持可用。"
      :description="typesError"
      class="dicts-view__alert"
    />

    <div class="dicts-layout">
      <aside class="dicts-layout__nav" aria-label="字典类型">
        <button
          v-for="t in types"
          :key="t.dictType"
          type="button"
          class="dicts-layout__type"
          :class="{ 'dicts-layout__type--active': activeType === t.dictType }"
          @click="activeType = t.dictType"
        >
          <span>{{ t.name ?? t.dictType }}</span>
          <code>{{ t.dictType }}</code>
        </button>
      </aside>

      <section class="dicts-layout__panel">
        <p v-if="activeType" class="muted dicts-view__active">
          当前类型：<code>{{ activeType }}</code>（{{ activeTypeName }}） · 共 {{ items.length }} 项
        </p>

        <el-alert
          v-if="itemsError"
          type="warning"
          :closable="false"
          show-icon
          :title="itemsError"
          class="dicts-view__alert"
        />

        <div class="dicts-layout__pending">
          <PendingBlock title="层级" hint="字典层级关系待接口接入" />
          <PendingBlock title="引用计数" hint="字典项引用计数待接口接入" />
          <PendingBlock title="被引用统计" hint="被引用汇总待接口接入" />
          <PendingBlock title="变更日志" hint="口径变更日志待接口接入" />
        </div>

        <el-table v-loading="itemsLoading" :data="items" border stripe>
          <el-table-column prop="itemCode" label="编码（只读）" min-width="120" />
          <el-table-column prop="itemLabel" label="标签" min-width="120" />
          <el-table-column prop="sort" label="排序" width="72" />
          <el-table-column label="颜色" min-width="100">
            <template #default="{ row }">
              <span v-if="row.color" class="dicts-view__color">
                <span class="dicts-view__color-dot" :style="{ background: row.color }" />
                {{ row.color }}
              </span>
              <span v-else class="muted">-</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="78">
            <template #default="{ row }">
              <el-tag v-if="(row.status ?? 1) === 1" type="success" size="small">启用</el-tag>
              <el-tag v-else type="info" size="small">停用</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
          <el-table-column prop="version" label="版本" width="62" />
          <el-table-column label="操作" min-width="130">
            <template #default="{ row }">
              <el-button size="small" @click="openEdit(row)">编辑</el-button>
              <el-button size="small" type="danger" @click="confirmRemove(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </section>
    </div>

    <el-dialog v-model="dialogVisible" :title="form.id == null ? '新增字典项' : '编辑字典项'" width="520px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="formRules" label-width="90px">
        <el-form-item label="所属类型">
          <el-input :model-value="activeType" disabled />
        </el-form-item>
        <el-form-item label="编码" prop="itemCode">
          <el-input v-model="form.itemCode" maxlength="32" :disabled="form.id != null" placeholder="如 HIGH / FEATURE" />
          <div v-if="form.id != null" class="muted dicts-view__hint">code 稳定不可改（BR-13）</div>
          <div v-else class="muted dicts-view__hint">字母/数字/中划线/下划线，长度 1-32</div>
        </el-form-item>
        <el-form-item label="标签" prop="itemLabel">
          <el-input v-model="form.itemLabel" maxlength="128" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="9999" />
        </el-form-item>
        <el-form-item label="颜色">
          <el-color-picker v-model="form.color" show-alpha />
          <el-input v-model="form.color" maxlength="32" placeholder="#f56c6c 或留空" class="dicts-view__color-input" />
        </el-form-item>
        <el-form-item v-if="form.id != null" label="状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="512" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="saving" @click="submitForm">
          {{ saving ? '提交中…' : '提交' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.dicts-view {
  padding: 18px 24px 24px;
  max-width: 1280px;
  margin: 0 auto;
  width: 100%;
  min-width: 0;
}

.dicts-view__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.dicts-view__head h2 {
  margin: 0 0 4px;
  font-size: 16px;
}

.dicts-view__head p {
  margin: 0;
  font-size: 12px;
}

.dicts-view__alert {
  margin-bottom: 12px;
}

.dicts-layout {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr);
  gap: var(--sp-4);
  align-items: start;
  min-width: 0;
}

.dicts-layout__nav {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  background: var(--c-surface);
  border: 1px solid var(--c-line);
  border-radius: var(--r-lg);
  padding: var(--sp-2);
  box-shadow: var(--shadow-card);
  min-width: 0;
}

.dicts-layout__type {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  width: 100%;
  padding: 9px var(--sp-3);
  border: none;
  border-radius: var(--r-md);
  background: transparent;
  color: var(--c-ink-2);
  font-size: var(--fs-13);
  text-align: left;
}

.dicts-layout__type:hover {
  background: var(--c-accent-tint);
}

.dicts-layout__type--active {
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-weight: 600;
}

.dicts-layout__type code {
  font-family: var(--font-mono);
  font-size: var(--fs-11);
  color: var(--c-ink-3);
}

.dicts-layout__panel {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}

.dicts-layout__pending {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}

@media (max-width: 1100px) {
  .dicts-layout__pending {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 767px) {
  .dicts-view {
    padding: 12px 14px 18px;
  }

  .dicts-layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .dicts-layout__nav {
    flex-direction: row;
    flex-wrap: wrap;
  }

  .dicts-layout__type {
    width: auto;
    flex: 1 1 120px;
  }

  .dicts-layout__pending {
    grid-template-columns: minmax(0, 1fr);
  }
}

.dicts-view__active {
  margin: 0 0 10px;
  font-size: 12px;
}

.dicts-view__color {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.dicts-view__color-dot {
  width: 12px;
  height: 12px;
  border-radius: 3px;
  border: 1px solid var(--line);
  display: inline-block;
}

.dicts-view__hint {
  font-size: 12px;
  line-height: 1.6;
}

.dicts-view__color-input {
  width: 160px;
  margin-left: 8px;
}
</style>
