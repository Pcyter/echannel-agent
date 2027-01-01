<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  fetchGraphDiagram,
  fetchGraphTrace,
  type DiagramType,
  type GraphTraceStep
} from '../api/graph'
import { errText } from '../rdmp/errors'
import PendingBlock from '../components/PendingBlock.vue'
import { userOptions } from '../rdmp/store'

/**
 * 流程视图（只读）：左侧流程结构图，右侧按流程实例查执行轨迹。
 *
 * - 结构图由后端 getGraph 生成，前端渲染；渲染依赖不可用时退化为可复制的原始文本
 * - 轨迹来自检查点历史，按时间顺序排列，点击某步查看该步状态快照
 * - 支持 ?view=graph&workflowId=xxx 深链，便于把某个实例发给别人
 */

const diagramText = ref('')
const diagramType = ref<DiagramType>('mermaid')
const diagramSvg = ref('')
const renderFailed = ref(false)
const diagramLoading = ref(false)
const diagramError = ref('')

const workflowId = ref('')
const trace = ref<GraphTraceStep[]>([])
const traceLoading = ref(false)
const traceError = ref('')
const queriedId = ref('')
const activeIndex = ref(-1)

const activeStep = computed<GraphTraceStep | null>(() =>
  activeIndex.value >= 0 ? (trace.value[activeIndex.value] ?? null) : null
)

const activeStateText = computed(() =>
  activeStep.value ? JSON.stringify(activeStep.value.state, null, 2) : ''
)

/** 需求分析委托的中文摘要与任务标识：只展示面向用户的字段，不渲染原始提示词或内部明细。 */
const activeDelegation = computed(() => {
  const state = activeStep.value?.state
  if (!state) return null
  const summary = typeof state.analysisSummary === 'string' ? state.analysisSummary.trim() : ''
  const taskId = typeof state.delegatedTaskId === 'string' ? state.delegatedTaskId.trim() : ''
  if (!summary && !taskId) return null
  const status = typeof state.status === 'string' ? state.status : ''
  return {
    label: summary ? '需求分析委托摘要' : '需求分析委托记录',
    summary: summary || '本次分析未返回可展示摘要',
    taskId,
    failed: status === 'FAILED'
  }
})

function nextLabel(step: GraphTraceStep): string {
  return step.next === '__END__' ? '（结束）' : step.next
}

function nodeLabel(step: GraphTraceStep): string {
  return step.node === '__START__' ? '流程起点' : step.node
}

async function loadDiagram(): Promise<void> {
  diagramLoading.value = true
  diagramError.value = ''
  renderFailed.value = false
  diagramSvg.value = ''
  try {
    const diagram = await fetchGraphDiagram(diagramType.value, userOptions())
    diagramText.value = diagram.content
    await renderDiagram()
  } catch (err) {
    diagramText.value = ''
    diagramError.value = errText(err)
  } finally {
    diagramLoading.value = false
  }
}

/** 动态引入渲染器：按需加载，失败即降级为原始文本，不影响轨迹查询。 */
async function renderDiagram(): Promise<void> {
  if (!diagramText.value) return
  try {
    const mermaid = (await import('mermaid')).default
    mermaid.initialize({ startOnLoad: false })
    const { svg } = await mermaid.render(`workflow-diagram-${Date.now()}`, diagramText.value)
    diagramSvg.value = svg
    renderFailed.value = false
  } catch {
    diagramSvg.value = ''
    renderFailed.value = true
  }
}

async function switchDiagramType(type: DiagramType): Promise<void> {
  if (diagramType.value === type) return
  diagramType.value = type
  await loadDiagram()
}

async function loadTrace(): Promise<void> {
  const id = workflowId.value.trim()
  if (!id) {
    ElMessage.warning('请先填写流程实例标识')
    return
  }
  traceLoading.value = true
  traceError.value = ''
  trace.value = []
  activeIndex.value = -1
  queriedId.value = id
  try {
    trace.value = await fetchGraphTrace(id, userOptions())
    if (trace.value.length > 0) {
      activeIndex.value = 0
    }
  } catch (err) {
    traceError.value = errText(err)
  } finally {
    traceLoading.value = false
  }
}

async function copyText(text: string, tip: string): Promise<void> {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(tip)
  } catch {
    ElMessage.warning('复制失败，请手动选中后复制')
  }
}

function copyLink(): void {
  const id = workflowId.value.trim()
  const url = new URL(window.location.href)
  url.searchParams.set('view', 'graph')
  if (id) {
    url.searchParams.set('workflowId', id)
  } else {
    url.searchParams.delete('workflowId')
  }
  void copyText(url.toString(), '链接已复制')
}

onMounted(async () => {
  const params = new URLSearchParams(window.location.search)
  const initialId = params.get('workflowId')
  if (initialId) {
    workflowId.value = initialId
  }
  await loadDiagram()
  if (initialId) {
    await loadTrace()
  }
})
</script>

<template>
  <div class="graph-view">
    <header class="graph-view__head">
      <div>
        <h2>流程视图</h2>
        <p class="muted">需求全生命周期结构图与实例执行轨迹（只读）；节点配置与统计待接口接入。</p>
      </div>
    </header>

    <div class="graph-view__pending">
      <PendingBlock title="节点配置" hint="节点负责人、时限与通过条件待接口接入" />
      <PendingBlock title="版本历史" hint="流程定义版本记录待接口接入" />
      <PendingBlock title="瓶颈统计" hint="节点停留时长统计待接口接入" />
      <PendingBlock title="在途 / 阻塞计数" hint="在途与阻塞聚合待接口接入" />
    </div>

    <div class="viewer">
    <section class="panel panel--diagram">
      <header class="panel__head">
        <h2>流程结构</h2>
        <div class="panel__actions">
          <el-radio-group :model-value="diagramType" size="small" @change="switchDiagramType">
            <el-radio-button value="mermaid">Mermaid</el-radio-button>
            <el-radio-button value="plantuml">PlantUML</el-radio-button>
          </el-radio-group>
          <el-button size="small" :disabled="!diagramText" @click="copyText(diagramText, '结构图源码已复制')">
            复制源码
          </el-button>
        </div>
      </header>

      <div v-if="diagramError" class="panel__error">{{ diagramError }}</div>
      <div v-else-if="diagramLoading" class="panel__hint">加载中…</div>
      <div v-else-if="renderFailed" class="panel__fallback">
        <p class="panel__hint">
          渲染器不可用（可能无法加载外部脚本），以下为结构图原始文本，可复制到支持该语法的编辑器中查看。
        </p>
        <pre class="code">{{ diagramText }}</pre>
      </div>
      <div v-else class="panel__svg" v-html="diagramSvg" />
    </section>

    <section class="panel panel--trace">
      <header class="panel__head">
        <h2>执行轨迹</h2>
        <div class="panel__actions">
          <el-input
            v-model="workflowId"
            size="small"
            placeholder="流程实例标识（workflowId）"
            class="panel__input"
            clearable
            @keyup.enter="loadTrace"
          />
          <el-button size="small" type="primary" :loading="traceLoading" @click="loadTrace">查询</el-button>
          <el-button size="small" @click="copyLink">复制链接</el-button>
        </div>
      </header>

      <div v-if="traceError" class="panel__error">{{ traceError }}</div>
      <div v-else-if="!queriedId" class="panel__hint">
        输入流程实例标识后查询；也可直接打开带 workflowId 参数的链接。
      </div>
      <div v-else-if="trace.length === 0" class="panel__hint">
        该流程实例没有检查点记录（{{ queriedId }}）。
      </div>
      <template v-else>
        <ol class="timeline">
          <li
            v-for="(step, index) in trace"
            :key="`${step.node}-${index}`"
            :class="['timeline__item', { 'timeline__item--active': index === activeIndex }]"
            @click="activeIndex = index"
          >
            <span class="timeline__index">{{ index + 1 }}</span>
            <div>
              <p class="timeline__node">{{ nodeLabel(step) }}</p>
              <p class="timeline__next">下一步：{{ nextLabel(step) }}</p>
            </div>
          </li>
        </ol>

        <div class="state">
          <div v-if="activeDelegation" class="delegation"
               :class="{ 'delegation--failed': activeDelegation.failed }">
            <p class="delegation__label">{{ activeDelegation.label }}</p>
            <p class="delegation__summary">{{ activeDelegation.summary }}</p>
            <p v-if="activeDelegation.taskId" class="delegation__task">
              委托任务：{{ activeDelegation.taskId }}
            </p>
          </div>
          <div class="state__head">
            <h3>状态快照</h3>
            <el-button size="small" text @click="copyText(activeStateText, '状态已复制')">复制</el-button>
          </div>
          <pre class="code">{{ activeStateText }}</pre>
        </div>
      </template>
    </section>
    </div>
  </div>
</template>

<style scoped>
.graph-view {
  padding: 18px 24px 24px;
  max-width: 1280px;
  margin: 0 auto;
  min-width: 0;
}

.graph-view__head {
  margin-bottom: var(--sp-4);
}

.graph-view__head h2 {
  margin: 0 0 4px;
  font-size: var(--fs-20);
}

.graph-view__head p {
  margin: 0;
  font-size: var(--fs-12);
}

.graph-view__pending {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
  margin-bottom: var(--sp-4);
}

.viewer {
  display: grid;
  grid-template-columns: minmax(0, 5fr) minmax(0, 6fr);
  gap: var(--sp-4);
  align-items: start;
  min-width: 0;
}

.panel {
  background: var(--c-surface);
  border: 1px solid var(--c-line);
  border-radius: var(--r-lg);
  padding: var(--sp-4) var(--sp-5);
  box-shadow: var(--shadow-card);
  min-width: 0;
}

.panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.panel__head h2 {
  margin: 0;
  font-size: 15px;
}

.panel__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.panel__input {
  width: 220px;
}

.panel__hint {
  font-size: var(--fs-12);
  color: var(--c-ink-3);
  margin: 0;
}

.panel__error {
  font-size: var(--fs-12);
  color: var(--c-red-text);
}

.panel__svg {
  overflow: auto;
  max-height: 70vh;
}

.panel__svg :deep(svg) {
  max-width: 100%;
  height: auto;
}

.code {
  margin: 0;
  padding: var(--sp-3);
  background: var(--c-paper);
  border: 1px solid var(--c-line);
  border-radius: var(--r-md);
  font-size: var(--fs-12);
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 52vh;
  overflow: auto;
}

.panel__fallback .code {
  margin-top: var(--sp-2);
}

.timeline {
  list-style: none;
  margin: 0 0 var(--sp-4);
  padding: 0;
}

.timeline__item {
  display: flex;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  border-left: 3px solid var(--c-line);
  border-radius: 0 var(--r-md) var(--r-md) 0;
  cursor: pointer;
}

.timeline__item:hover {
  background: var(--c-accent-tint);
}

.timeline__item--active {
  border-left-color: var(--c-accent);
  background: var(--c-accent-soft);
}

.timeline__index {
  flex: 0 0 20px;
  height: 20px;
  border-radius: 50%;
  background: var(--c-accent);
  color: var(--c-surface);
  font-size: var(--fs-11);
  display: grid;
  place-items: center;
}

.timeline__node {
  margin: 0;
  font-size: var(--fs-13);
  font-weight: 600;
}

.timeline__next {
  margin: 2px 0 0;
  font-size: var(--fs-12);
  color: var(--c-ink-3);
}

.delegation {
  margin-bottom: var(--sp-3);
  padding: var(--sp-3);
  background: var(--c-blue-soft);
  border: 1px solid var(--c-blue);
  border-radius: var(--r-md);
}

.delegation--failed {
  background: var(--c-red-soft);
  border-color: var(--c-red);
}

.delegation__label {
  margin: 0 0 4px;
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--c-ink-2);
}

.delegation__summary {
  margin: 0;
  font-size: var(--fs-13);
  line-height: 1.6;
  word-break: break-word;
}

.delegation__task {
  margin: 6px 0 0;
  font-size: var(--fs-11);
  color: var(--c-ink-3);
}

.state__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.state__head h3 {
  margin: 0 0 6px;
  font-size: var(--fs-13);
}

@media (max-width: 1100px) {
  .graph-view__pending {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .viewer {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 767px) {
  .graph-view {
    padding: 12px 14px 18px;
  }

  .graph-view__pending {
    grid-template-columns: minmax(0, 1fr);
  }

  .panel__input {
    width: 100%;
  }
}
</style>
