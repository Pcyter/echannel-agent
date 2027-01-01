<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import ConversationSidebar from './ConversationSidebar.vue'
import { api, newTaskId } from '../api/client'
import { AGUI_EVENTS, aguiStream, extractInterrupt, newAguiThreadId } from '../api/agui'
import { ApiError, newTraceId } from '../api/http'
import type { AguiEvent, AguiInterrupt, AguiResume } from '../api/agui'
import type { StreamHandle } from '../api/http'
import type {
  ChatResponse,
  ConversationAssistant,
  ConversationDetail,
  ConversationSummary,
  ThinkingStep
} from '../types'

/**
 * 对话面板（ADR 后续调整）：内嵌于右侧 AI 抽屉，不再与运行状态/工具清单同屏。
 * 会话历史收进「历史」按钮，点开才浮出（不常驻占宽），组件本身仍复用 ConversationSidebar。
 */

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })
const emit = defineEmits<{ (e: 'close'): void }>()

interface RetryContext {
  input: string
  traceId: string
  taskId: string
}

interface Item {
  id: number
  role: 'user' | 'assistant'
  text: string
  meta?: ChatResponse
  error?: boolean
  /** 从历史记录回填的消息不展示本轮模型用量 */
  fromHistory?: boolean
  /** 本轮思考过程；完成后自动收起，可手动展开回看 */
  thinking: ThinkingStep[]
  thinkingOpen: boolean
  /** 中断后可按同一任务标识重试，服务端幂等不重复写入 */
  retry?: RetryContext
  /** AG-UI 写操作确认中断，决策后同 threadId 带 resume[] 恢复 */
  interrupt?: AguiInterrupt | null
  /** 用户插话气泡：运行中补充内容，不新建助手轮次 */
  kind?: 'interjection' | 'queued'
  interjectionSeq?: number
  mergeState?: 'PENDING' | 'APPLIED' | 'UNMERGED'
  interjectionNote?: string
  /** 追加排队状态：本轮结束后自动作为下一轮发送 */
  queueState?: 'WAITING' | 'SENT'
  /** 本轮被主动停止：保留已到达正文与思考过程 */
  cancelled?: boolean
  cancelReason?: string
  cancelWriteOccurred?: boolean
}

/** AG-UI 事件流开关：默认关闭保持既有 SSE 契约；开启后走独立运行时 :8082 */
const aguiEnabled = import.meta.env.VITE_AGUI_ENABLED === 'true'

let seq = 0
const sessionId = ref(newTrace())
const input = ref('')
const items = ref<Item[]>([])
const loading = ref(false)
const authorizedTools = ref<string[]>([])
const historyItems = ref<ConversationSummary[]>([])
const historyAvailable = ref(true)
/** 抽屉里历史默认收起；整页嵌入时宽屏常驻、窄屏收起由「历史」按钮浮出 */
const historyOpen = ref(props.embedded && window.innerWidth >= 1024)
/** 当前加载阶段的最新摘要，替换静态「正在理解并处理…」 */
const loadingSummary = ref('')
const activeStream = ref<StreamHandle | null>(null)
/** 当前活动轮的任务标识与完成 Promise：用于插话/停止与停止并重发。 */
const activeTaskId = ref<string | null>(null)
let activeTurnPromise: Promise<void> | null = null
/** 生成期间提交的「追加任务」消息：本轮收口后自动依次作为新对话轮发送。 */
const queuedFollowUps: Array<{ text: string; item: Item }> = []
/** 任务队列区条目：排队中的消息，在消息窗口上部集中呈现与操作 */
const taskItems = computed(() => items.value.filter(item => item.kind === 'queued'))
/** 消息流条目：排队中的消息不混入气泡流，自动发送（kind 置空）后回归 */
const flowItems = computed(() => items.value.filter(item => item.kind !== 'queued'))
/** 正在通过输入框修改的排队消息 id：Enter 确认原位更新，Esc 取消还原。 */
const editingQueuedId = ref<number | null>(null)
const writeTools = [
  { value: 'rdmp_requirement_create', label: '新增需求' },
  { value: 'rdmp_requirement_approve', label: '审批需求' },
  { value: 'rdmp_requirement_reject', label: '驳回需求' }
]
const examples = ['你能做什么？', '帮我查一下最近的需求', '帮我建一条需求']
const listRef = ref<HTMLElement | null>(null)

/** 距底部阈值：小于该距离视为“贴底”，正文增量才自动跟随滚动。 */
const STICKY_BOTTOM_PX = 40
/** 流式正文增量缓冲：按帧合并后统一更新文本并重解析 Markdown，避免每个片段全量渲染。 */
const pendingDeltas = new Map<number, string>()
const pendingReset = new Set<number>()
let flushFrame: number | null = null
let flushTimer: ReturnType<typeof setTimeout> | null = null

function useExample(text: string) {
  input.value = text
}

function newTrace(): string {
  return 'sess-' + Math.random().toString(16).slice(2, 10)
}

function isNearBottom(): boolean {
  const el = listRef.value
  if (!el) return true
  return el.scrollHeight - el.scrollTop - el.clientHeight <= STICKY_BOTTOM_PX
}

async function scrollToBottom(force = false) {
  if (!force && !isNearBottom()) {
    return
  }
  await nextTick()
  if (listRef.value) {
    listRef.value.scrollTop = listRef.value.scrollHeight
  }
}

function appendAnswerDelta(item: Item, delta: string) {
  if (!delta) return
  pendingDeltas.set(item.id, (pendingDeltas.get(item.id) ?? '') + delta)
  scheduleFlush()
}

function resetAnswerText(item: Item) {
  pendingDeltas.delete(item.id)
  pendingReset.add(item.id)
  item.text = ''
  scheduleFlush()
}

function clearPending(id: number) {
  pendingDeltas.delete(id)
  pendingReset.delete(id)
}

function applyPending(item: Item) {
  if (pendingReset.has(item.id)) {
    pendingReset.delete(item.id)
    pendingDeltas.delete(item.id)
    item.text = ''
  }
  const chunk = pendingDeltas.get(item.id)
  if (chunk) {
    pendingDeltas.delete(item.id)
    item.text += chunk
  }
}

function flushPending(itemsToFlush: Item[] = items.value) {
  for (const target of itemsToFlush) {
    applyPending(target)
  }
}

function scheduleFlush() {
  if (flushFrame !== null || flushTimer !== null) return
  if (typeof requestAnimationFrame === 'function') {
    flushFrame = requestAnimationFrame(() => {
      flushFrame = null
      flushPending()
      void scrollToBottom()
    })
  } else {
    flushTimer = setTimeout(() => {
      flushTimer = null
      flushPending()
      void scrollToBottom()
    }, 50)
  }
}

function cancelScheduledFlush() {
  if (flushFrame !== null && typeof cancelAnimationFrame === 'function') {
    cancelAnimationFrame(flushFrame)
  }
  flushFrame = null
  if (flushTimer !== null) {
    clearTimeout(flushTimer)
  }
  flushTimer = null
}

async function refreshHistory() {
  try {
    const page = await api.conversations(20)
    historyItems.value = page.items
    historyAvailable.value = page.available
  } catch {
    historyAvailable.value = false
  }
}

function stepsOf(steps: string[] | undefined): ThinkingStep[] {
  return (steps ?? []).map((summary, i) => ({
    seq: i + 1,
    phase: 'ANSWER',
    summary,
    elapsedMs: 0
  }))
}

function renderMarkdown(text: string): string {
  if (!text) return ''
  const raw = marked.parse(text, { breaks: true, gfm: true }) as string
  return DOMPurify.sanitize(raw)
}

function toMeta(assistant: ConversationAssistant): ChatResponse {
  return {
    sessionId: sessionId.value,
    taskId: '',
    text: assistant.text,
    evidence: assistant.evidence ?? [],
    confidence: assistant.confidence ?? 'MEDIUM',
    actions: assistant.actions ?? [],
    usage: { promptTokens: 0, completionTokens: 0, latencyMs: 0, model: '历史记录' },
    degraded: assistant.degraded ?? false,
    degradeReason: assistant.degradeReason ?? null,
    status: assistant.status ?? 'COMPLETED',
    steps: assistant.steps ?? [],
    clarification: assistant.clarification ?? null
  }
}

function mapTurns(detail: ConversationDetail): Item[] {
  const mapped: Item[] = []
  for (const turn of detail.turns) {
    mapped.push({ id: ++seq, role: 'user', text: turn.user, thinking: [], thinkingOpen: false })
    mapped.push({
      id: ++seq,
      role: 'assistant',
      text: turn.assistant.text,
      meta: toMeta(turn.assistant),
      fromHistory: true,
      thinking: stepsOf(turn.assistant.steps),
      thinkingOpen: false
    })
  }
  return mapped
}

async function openConversation(id: string) {
  if (loading.value || !id) {
    return
  }
  clearQueuedFollowUps()
  sessionId.value = id
  historyOpen.value = false
  try {
    const detail = await api.conversation(id)
    items.value = mapTurns(detail)
    await scrollToBottom()
  } catch {
    items.value = []
    await refreshHistory()
  }
}

function newConversation() {
  clearQueuedFollowUps()
  sessionId.value = newTrace()
  items.value = []
  historyOpen.value = false
}

async function renameConversation(id: string, title: string) {
  try {
    await api.renameConversation(id, title)
    await refreshHistory()
  } catch (e) {
    window.alert(e instanceof Error ? e.message : '重命名失败，请稍后重试')
  }
}

async function deleteConversation(id: string) {
  try {
    await api.deleteConversation(id)
    if (id === sessionId.value) {
      newConversation()
    }
    await refreshHistory()
  } catch (e) {
    window.alert(e instanceof Error ? e.message : '删除失败，请稍后重试')
  }
}

function applyResult(item: Item, data: ChatResponse) {
  clearPending(item.id)
  item.text = data.text
  item.meta = data
  if (item.thinking.length === 0) {
    item.thinking = stepsOf(data.steps)
  }
  // 思考完成后自动收起，最终结果留在对话区
  item.thinkingOpen = false
  refreshHistory()
}

function applyError(item: Item, e: unknown) {
  clearPending(item.id)
  item.text = e instanceof Error ? e.message : '请求失败'
  item.error = true
  item.thinkingOpen = false
}

function markPendingInterjectionsUnmerged() {
  for (const item of items.value) {
    if (item.kind === 'interjection' && item.mergeState === 'PENDING') {
      item.mergeState = 'UNMERGED'
      item.interjectionNote = item.interjectionNote ?? '当前轮已结束，补充未并入'
    }
  }
}

/** 生成中提交「插话」：把排队消息立即并入当前运行中的模型上下文，不新建助手轮次。 */
async function interjectQueued(item: Item) {
  const taskId = activeTaskId.value
  if (!taskId || aguiEnabled) {
    // 不支持插话的通道按钮已置灰；通道或任务缺失时静默返回
    return
  }
  const text = item.text
  const itemsIndex = items.value.findIndex(it => it.id === item.id)
  const queueIndex = queuedFollowUps.findIndex(q => q.item.id === item.id)
  removeQueued(item.id)
  const interjection: Item = {
    id: ++seq,
    role: 'user',
    text,
    thinking: [],
    thinkingOpen: false,
    kind: 'interjection',
    mergeState: 'PENDING'
  }
  if (itemsIndex >= 0) {
    items.value.splice(Math.min(itemsIndex, items.value.length), 0, interjection)
  } else {
    items.value.push(interjection)
  }
  await scrollToBottom()
  try {
    const res = await api.interject(sessionId.value, taskId, text)
    if (interjection.interjectionSeq == null) {
      interjection.interjectionSeq = res.seq
    }
    if (!res.accepted) {
      interjection.mergeState = 'UNMERGED'
      interjection.interjectionNote = res.message ?? '补充未被接收'
    }
  } catch {
    // 提交失败：撤下插话气泡，按原文放回队列原位置，本轮收口后仍自动发送
    const idx = items.value.findIndex(it => it.id === interjection.id)
    if (idx >= 0) {
      items.value.splice(idx, 1)
    }
    queuedFollowUps.splice(
      queueIndex >= 0 ? Math.min(queueIndex, queuedFollowUps.length) : queuedFollowUps.length,
      0, { text, item }
    )
    if (itemsIndex >= 0) {
      items.value.splice(Math.min(itemsIndex, items.value.length), 0, item)
    } else {
      items.value.push(item)
    }
  }
}

/** 生成中提交「追加任务」：不打断当前轮，等本轮收口后自动以新对话轮继续执行。 */
function enqueueFollowUp(text: string) {
  input.value = ''
  const item: Item = {
    id: ++seq,
    role: 'user',
    text,
    thinking: [],
    thinkingOpen: false,
    kind: 'queued',
    queueState: 'WAITING'
  }
  items.value.push(item)
  queuedFollowUps.push({ text, item })
  void scrollToBottom()
}

function clearQueuedFollowUps() {
  if (queuedFollowUps.length === 0 && editingQueuedId.value == null) {
    return
  }
  editingQueuedId.value = null
  if (queuedFollowUps.length === 0) {
    return
  }
  const pendingIds = new Set(queuedFollowUps.map(q => q.item.id))
  queuedFollowUps.length = 0
  items.value = items.value.filter(item => !pendingIds.has(item.id))
}

function removeQueued(id: number) {
  const index = queuedFollowUps.findIndex(q => q.item.id === id)
  if (index >= 0) {
    queuedFollowUps.splice(index, 1)
  }
  items.value = items.value.filter(item => item.id !== id)
  if (editingQueuedId.value === id) {
    editingQueuedId.value = null
    input.value = ''
  }
}

/** 修改排队消息：文本回填输入框，Enter 确认原位更新，Esc 取消还原。 */
function startEditQueued(item: Item) {
  if (editingQueuedId.value != null) {
    return
  }
  editingQueuedId.value = item.id
  input.value = item.text
}

function commitEditQueued() {
  const id = editingQueuedId.value
  if (id == null) {
    return
  }
  const text = input.value.trim()
  const target = queuedFollowUps.find(q => q.item.id === id)
  if (target && text) {
    target.text = text
    target.item.text = text
  }
  editingQueuedId.value = null
  input.value = ''
  void runNextQueuedFollowUp()
}

function cancelEditQueued() {
  editingQueuedId.value = null
  input.value = ''
  void runNextQueuedFollowUp()
}

async function runNextQueuedFollowUp() {
  // 用户正在修改队首消息时不自动发送，确认或取消后恢复
  if (loading.value || editingQueuedId.value != null) {
    return
  }
  const next = queuedFollowUps.shift()
  if (!next) {
    return
  }
  next.item.kind = undefined
  next.item.queueState = 'SENT'
  await runTurn(next.text, authorizedTools.value, undefined, next.item)
}

async function stopTurn() {
  if (!loading.value) {
    return
  }
  clearQueuedFollowUps()
  if (aguiEnabled) {
    // 不支持服务端停止的通道按钮已置灰
    return
  }
  const taskId = activeTaskId.value
  if (!taskId) {
    return
  }
  try {
    await api.cancelTurn(sessionId.value, taskId)
  } catch (e) {
    window.alert(e instanceof Error ? e.message : '停止失败，请稍后重试')
  }
}

async function resendCancelled(item: Item) {
  if (loading.value || !item.retry) {
    return
  }
  await runTurn(item.retry.input, authorizedTools.value)
}

function editCancelled(item: Item) {
  if (item.retry) {
    input.value = item.retry.input
  }
}

async function runTurn(text: string, allowed: string[], reuse?: RetryContext, existingUserItem?: Item) {
  const traceId = reuse?.traceId ?? newTraceId()
  const taskId = reuse?.taskId ?? newTaskId()
  if (!reuse && !existingUserItem) {
    items.value.push({ id: ++seq, role: 'user', text, thinking: [], thinkingOpen: false })
  }
  const item: Item = {
    id: ++seq,
    role: 'assistant',
    text: '',
    thinking: [],
    thinkingOpen: true,
    retry: { input: text, traceId, taskId }
  }
  items.value.push(item)
  input.value = ''
  loading.value = true
  loadingSummary.value = '正在理解并处理…'
  activeTaskId.value = taskId
  await scrollToBottom(true)

  let gotThinking = false
  let gotResult = false
  const run = (async () => {
  try {
    const handle = aguiEnabled
      ? runAguiTurn(item, text, traceId, taskId, [], () => { gotThinking = true }, () => { gotResult = true })
      : api.chatStream(sessionId.value, text, allowed, traceId, taskId, (event) => {
      if (event.event === 'thinking') {
        gotThinking = true
        item.thinking.push(event.data)
        item.thinkingOpen = true
        loadingSummary.value = event.data.summary
        scrollToBottom()
      } else if (event.event === 'text-delta') {
        if (event.data.reset) {
          resetAnswerText(item)
        } else {
          appendAnswerDelta(item, event.data.delta)
        }
      } else if (event.event === 'interjection-accepted') {
        const target = items.value.find(it => it.kind === 'interjection'
          && (it.interjectionSeq === event.data.seq
            || (it.interjectionSeq == null && it.mergeState === 'PENDING')))
        if (target) {
          target.interjectionSeq = event.data.seq
          if (!target.text && event.data.input) {
            target.text = event.data.input
          }
        }
      } else if (event.event === 'interjection-applied') {
        const target = items.value.find(it => it.kind === 'interjection'
          && it.interjectionSeq === event.data.seq)
        if (target) {
          target.mergeState = 'APPLIED'
          target.interjectionNote = undefined
        }
      } else if (event.event === 'cancelled') {
        gotResult = true
        markPendingInterjectionsUnmerged()
        flushPending([item])
        item.cancelled = true
        item.cancelReason = event.data.reason
        item.cancelWriteOccurred = event.data.writeOccurred
        if (!item.text && event.data.partialText) {
          item.text = event.data.partialText
        }
        item.thinkingOpen = false
        loadingSummary.value = ''
        scrollToBottom()
      } else if (event.event === 'result') {
        gotResult = true
        markPendingInterjectionsUnmerged()
        applyResult(item, event.data)
        scrollToBottom()
      } else if (event.event === 'error') {
        gotResult = true
        markPendingInterjectionsUnmerged()
        applyError(item, new ApiError(-1, event.data.message || '本次未能完成，请稍后重试。', event.data.traceId ?? traceId))
      }
    })
    activeStream.value = handle
    await handle.done
    if (!gotResult) {
      throw new ApiError(-1, '连接已中断，未收到最终结果。', traceId)
    }
  } catch (e) {
    if (item.cancelled) {
      // 已收到 cancelled 终态或停止成功后的收口：不回退同步 /chat，不覆盖部分内容
    } else if (!gotThinking && !gotResult) {
      // 尚未收到任何阶段帧：自动回退同步接口，沿用同一任务标识保证幂等
      try {
        const data = await api.chat(sessionId.value, text, allowed, traceId, taskId)
        applyResult(item, data)
      } catch (fallbackError) {
        applyError(item, fallbackError)
      }
    } else if (!gotResult) {
      // 已收到阶段帧后中断：不自动重放可能已执行的写操作，给出可读原因与追踪号供用户手动重试
      applyError(item, new ApiError(-1,
        `本次未能完成，连接已中断。请稍后重试（追踪号：${traceId}）。`, traceId))
    }
  } finally {
    activeStream.value = null
    activeTaskId.value = null
    loading.value = false
    loadingSummary.value = ''
    flushPending([item])
    await scrollToBottom()
  }
  })()
  activeTurnPromise = run
  await run
  void runNextQueuedFollowUp()
}

/** 把 AG-UI 帧映射到既有思考折叠区与助手回复，不新增第二条助手气泡。 */
function runAguiTurn(item: Item, text: string, traceId: string, taskId: string,
                     resume: AguiResume[], onThinking: () => void, onResult: () => void): StreamHandle {
  let phaseSeq = item.thinking.length
  return aguiStream(newAguiThreadId(sessionId.value), text, traceId, taskId, resume, (event: AguiEvent) => {
    if (event.type === AGUI_EVENTS.REASONING_MESSAGE_CONTENT && event.delta) {
      onThinking()
      phaseSeq += 1
      item.thinking.push({ seq: phaseSeq, phase: event.name ?? 'ANSWER', summary: event.delta, elapsedMs: 0 })
      item.thinkingOpen = true
      loadingSummary.value = event.delta
      scrollToBottom()
    } else if (event.type === AGUI_EVENTS.TEXT_MESSAGE_START) {
      // 新的正文消息开始：丢弃此前已显示的过渡文本（含工具轮话术）
      resetAnswerText(item)
    } else if (event.type === AGUI_EVENTS.TEXT_MESSAGE_CONTENT && event.delta) {
      appendAnswerDelta(item, event.delta)
    } else if (event.type === AGUI_EVENTS.RUN_FINISHED) {
      flushPending([item])
      onResult()
      item.interrupt = extractInterrupt(event.outcome)
      item.thinkingOpen = false
      if (!item.meta) {
        item.meta = {
          sessionId: sessionId.value,
          taskId,
          text: item.text,
          evidence: [],
          confidence: 'MEDIUM',
          actions: [],
          usage: { promptTokens: 0, completionTokens: 0, latencyMs: 0, model: 'AG-UI' },
          degraded: event.outcome?.status === 'failed',
          degradeReason: null,
          status: item.interrupt ? 'NEEDS_CLARIFICATION' : 'COMPLETED',
          steps: item.thinking.map(s => s.summary),
          clarification: null
        }
      }
      refreshHistory()
    } else if (event.type === AGUI_EVENTS.RUN_ERROR) {
      onResult()
      applyError(item, new ApiError(-1, event.delta || '问答服务暂不可用，请稍后重试。', traceId))
    }
  })
}

/** 以同一 threadId 带 resume[] 恢复 AG-UI 中断，写操作仅执行一次或零次。 */
async function resumeInterrupt(item: Item, decision: 'APPROVE' | 'REJECT') {
  if (loading.value || !item.interrupt || !item.retry) {
    return
  }
  const interrupt = item.interrupt
  const retry = item.retry
  item.interrupt = null
  item.text = ''
  item.thinking = []
  item.error = false
  item.meta = undefined
  loading.value = true
  loadingSummary.value = decision === 'APPROVE' ? '正在按授权继续执行…' : '已取消本次操作…'
  let gotResult = false
  try {
    const resume: AguiResume[] = [{ interruptId: interrupt.interruptId, decision, opinion: '' }]
    const handle = runAguiTurn(item, retry.input, retry.traceId, retry.taskId, resume,
      () => {}, () => { gotResult = true })
    activeStream.value = handle
    await handle.done
    if (!gotResult) {
      throw new ApiError(-1, '连接已中断，请稍后重试。', retry.traceId)
    }
  } catch (e) {
    applyError(item, e)
  } finally {
    activeStream.value = null
    loading.value = false
    loadingSummary.value = ''
    flushPending([item])
    await scrollToBottom()
  }
}

async function send() {
  const text = input.value.trim()
  if (!text) {
    return
  }
  // 输入框正承载排队消息修改：Enter 视为确认，不发送新消息
  if (editingQueuedId.value != null) {
    commitEditQueued()
    return
  }
  if (loading.value) {
    enqueueFollowUp(text)
    return
  }
  await runTurn(text, authorizedTools.value)
}

async function retryTurn(item: Item) {
  if (loading.value || !item.retry) {
    return
  }
  const index = items.value.findIndex(candidate => candidate.id === item.id)
  if (index >= 0) {
    items.value.splice(index, 1)
  }
  await runTurn(item.retry.input, authorizedTools.value, item.retry)
}

onBeforeUnmount(() => {
  clearQueuedFollowUps()
  activeStream.value?.abort()
  cancelScheduledFlush()
})

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && editingQueuedId.value != null) {
    // 只取消编辑：阻止冒泡，避免外层抽屉把 Esc 当作关闭指令
    event.preventDefault()
    event.stopPropagation()
    cancelEditQueued()
    return
  }
  if (event.key !== 'Enter' || event.shiftKey || event.isComposing) {
    return
  }
  event.preventDefault()
  send()
}

function confidenceText(meta?: ChatResponse): string {
  if (!meta) return ''
  return { HIGH: '高', MEDIUM: '中', LOW: '低' }[meta.confidence]
}

function confidenceClass(meta?: ChatResponse): string {
  if (!meta) return ''
  if (meta.confidence === 'HIGH') return 'tag--ok'
  if (meta.confidence === 'LOW') return 'tag--danger'
  return 'tag--warn'
}

onMounted(async () => {
  await refreshHistory()
})
</script>

<template>
  <section class="chat" :class="{ 'chat--embedded': embedded }">
    <header class="chat__head">
      <div class="chat__head-left">
        <button class="ghost chat__toggle" type="button" @click="historyOpen = !historyOpen">历史</button>
        <div class="chat__title">
          <h2>AI 助手</h2>
          <p class="muted">会话 {{ sessionId }}</p>
        </div>
      </div>
      <div class="chat__head-right">
        <button class="ghost" type="button" @click="newConversation">新建会话</button>
        <button v-if="!embedded" class="icon-btn" type="button" aria-label="关闭 AI 助手" @click="emit('close')">✕</button>
      </div>
    </header>

    <div class="chat__body">
      <ConversationSidebar
        :items="historyItems"
        :active-id="sessionId"
        :available="historyAvailable"
        :open="historyOpen"
        @select="openConversation"
        @create="newConversation"
        @rename="renameConversation"
        @remove="deleteConversation"
      />

      <div class="chat__main">
        <div ref="listRef" class="chat__list">
          <div v-if="items.length === 0" class="empty muted">
            <p class="empty__lead">
              我是「电子渠道 Agent 能力底座演示助手」：可以介绍平台能做什么、查询需求，
              勾选下方授权项后还能帮你新增、审批或驳回需求。
            </p>
            <div class="empty__examples">
              <button v-for="example in examples" :key="example" class="ghost" type="button" @click="useExample(example)">
                {{ example }}
              </button>
            </div>
          </div>

          <div
            v-for="item in flowItems"
            :key="item.id"
            class="msg"
            :class="[`msg--${item.role}`, item.error ? 'msg--error' : '']"
          >
            <div
              v-if="item.role === 'assistant' && !item.error"
              class="msg__body md"
              v-html="renderMarkdown(item.text)"
            ></div>
            <div v-else class="msg__body pre">{{ item.text }}</div>

            <div v-if="item.kind === 'interjection'" class="msg__meta">
              <span class="tag" :class="item.mergeState === 'APPLIED' ? 'tag--ok' : 'tag--warn'">
                插话 · {{ item.mergeState === 'PENDING' ? '待并入' : item.mergeState === 'APPLIED' ? '已并入' : '未并入' }}
              </span>
              <span v-if="item.interjectionNote" class="muted">{{ item.interjectionNote }}</span>
            </div>

            <div v-if="item.meta" class="msg__meta">
              <span class="tag" :class="confidenceClass(item.meta)">
                置信度 {{ confidenceText(item.meta) }}
              </span>
              <span v-if="item.meta.status === 'NEEDS_CLARIFICATION'" class="tag tag--warn">待补充</span>
              <span class="tag" v-if="item.meta.degraded">已降级</span>
              <span v-if="!item.fromHistory" class="muted">
                {{ item.meta.usage.model }} · {{ item.meta.usage.completionTokens }} tok
              </span>
              <span v-else class="muted">历史记录</span>
            </div>

            <div v-if="item.thinking.length" class="thinking">
              <button type="button" class="thinking__toggle" @click="item.thinkingOpen = !item.thinkingOpen">
                <span>{{ item.thinkingOpen ? '收起思考过程' : '思考过程' }}</span>
                <span class="muted">{{ item.thinking.length }} 步</span>
              </button>
              <ol v-show="item.thinkingOpen" class="thinking__list">
                <li v-for="step in item.thinking" :key="step.seq">
                  <span>{{ step.summary }}</span>
                  <span v-if="step.elapsedMs" class="muted">{{ (step.elapsedMs / 1000).toFixed(1) }}s</span>
                </li>
              </ol>
            </div>

            <button
              v-if="item.retry && item.error && !item.fromHistory"
              type="button"
              class="ghost thinking__retry"
              @click="retryTurn(item)"
            >
              重试
            </button>

            <div v-if="item.cancelled" class="warnbox">
              已停止{{ item.cancelWriteOccurred ? '（本轮已执行写操作，不回滚）' : '' }}
              <span v-if="item.cancelReason" class="muted">｜{{ item.cancelReason }}</span>
              <div class="chat__actions">
                <button type="button" @click="resendCancelled(item)">重新发送</button>
                <button type="button" class="ghost" @click="editCancelled(item)">编辑后重发</button>
              </div>
            </div>

            <div v-if="item.meta?.clarification?.fields?.length" class="warnbox">
              待确认：{{ item.meta.clarification.fields.join('、') }}
              <span v-if="item.meta.clarification.prompt">｜{{ item.meta.clarification.prompt }}</span>
            </div>

            <div v-if="item.meta?.degradeReason" class="warnbox">
              本次未能完成：{{ item.meta.degradeReason }}
            </div>

            <div v-if="item.interrupt" class="warnbox">
              待确认：{{ item.interrupt.prompt }}
              <div class="chat__actions">
                <button type="button" @click="resumeInterrupt(item, 'APPROVE')">批准并继续</button>
                <button type="button" class="ghost" @click="resumeInterrupt(item, 'REJECT')">驳回</button>
              </div>
            </div>

            <ul v-if="item.meta?.evidence?.length" class="evidence">
              <li v-for="(e, i) in item.meta.evidence" :key="i">
                <span class="evidence__src">{{ e.source }}:{{ e.line }}</span>
                <span class="muted">{{ e.ts }}</span>
                <div class="pre">{{ e.snippet }}</div>
              </li>
            </ul>
          </div>

          <p v-if="loading" class="muted">{{ loadingSummary || '正在理解并处理…' }}</p>
        </div>

        <footer class="chat__input">
          <div v-if="taskItems.length" class="chat__tasks">
            <div class="chat__tasks-head">
              <span class="tag tag--warn">任务队列 {{ taskItems.length }}</span>
              <span class="muted">本轮结束后按顺序自动发送</span>
            </div>
            <ul class="chat__tasks-list">
              <li
                v-for="task in taskItems"
                :key="task.id"
                class="chat__tasks-item"
                :class="{ 'chat__tasks-item--editing': task.id === editingQueuedId }"
              >
                <span class="chat__tasks-text" :title="task.text">{{ task.text }}</span>
                <span v-if="task.id === editingQueuedId" class="muted chat__tasks-note">修改中…</span>
                <div class="chat__tasks-ops">
                  <button
                    type="button"
                    class="op op--primary"
                    :disabled="aguiEnabled || editingQueuedId != null"
                    title="插话：立即并入当前回答，不新建轮次"
                    @click="interjectQueued(task)"
                  >插话</button>
                  <button
                    type="button"
                    class="op"
                    :disabled="editingQueuedId != null"
                    title="修改后继续排队"
                    @click="startEditQueued(task)"
                  >修改</button>
                  <button
                    type="button"
                    class="op op--danger"
                    title="从队列删除，不再发送"
                    @click="removeQueued(task.id)"
                  >删除</button>
                </div>
              </li>
            </ul>
          </div>
          <textarea
            v-model="input"
            rows="2"
            :placeholder="editingQueuedId != null
              ? '正在修改排队消息：Enter 确认，Esc 取消'
              : loading
                ? '生成中，直接发送将加入队列'
                : '输入消息，Enter 发送，Shift+Enter 换行'"
            @keydown="onKeydown"
          ></textarea>
          <div class="chat__tools">
            <span>写授权：</span>
            <label v-for="tool in writeTools" :key="tool.value">
              <input v-model="authorizedTools" type="checkbox" :value="tool.value" /> {{ tool.label }}
            </label>
          </div>
          <div class="chat__actions">
            <div class="chat__buttons">
              <button
                v-if="loading"
                type="button"
                class="stop-btn"
                title="停止当前生成"
                :disabled="aguiEnabled"
                @click="stopTurn"
              >停止</button>
              <button v-else type="button" :disabled="!input.trim()" @click="send">发送</button>
            </div>
          </div>
        </footer>
      </div>
    </div>
  </section>
</template>

<style scoped>
.chat {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: #fff;
}

.chat__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 14px 24px;
  border-bottom: 1px solid var(--line);
  flex-shrink: 0;
}

.chat__head-left,
.chat__head-right {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.chat__title {
  min-width: 0;
}

.chat__title h2 {
  margin: 0;
  font-size: 15px;
  line-height: 1.3;
}

.chat__title p {
  margin: 0;
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat__body {
  flex: 1;
  display: flex;
  min-height: 0;
  position: relative;
}

/* 历史面板浮在消息区上方，不常驻占宽 */
.chat__body :deep(.history) {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 248px;
  z-index: 6;
  box-shadow: 8px 0 24px rgba(23, 37, 63, 0.08);
}

/* 整页嵌入模式：会话列表常驻占宽，宽屏与对话主体、上下文栏并列 */
.chat--embedded .chat__body :deep(.history) {
  position: static;
  width: 240px;
  min-width: 240px;
  z-index: auto;
  box-shadow: none;
  background: var(--c-paper);
}

@media (max-width: 1023px) {
  .chat--embedded .chat__body :deep(.history) {
    position: absolute;
    top: 0;
    bottom: 0;
    left: 0;
    width: min(280px, 86vw);
    min-width: 0;
    z-index: 6;
    box-shadow: var(--shadow-float);
    background: var(--c-surface);
  }
}

.chat__main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
}

.ghost {
  background: transparent;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 5px 12px;
  color: var(--muted);
  font-size: 13px;
}

.chat__toggle {
  padding: 5px 10px;
}

.icon-btn {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: #fff;
  color: var(--muted);
  display: grid;
  place-items: center;
  font-size: 13px;
}

.icon-btn:hover {
  background: #f5f7fa;
}

.chat__list {
  flex: 1;
  overflow: auto;
  padding: 20px 24px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-height: 0;
}

.empty {
  margin: auto;
  max-width: 420px;
  font-size: 13px;
  line-height: 1.75;
}

.empty__lead {
  margin: 0 0 10px;
}

.empty__examples {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

/* 大屏模式：助手消息占满主列，长表格与长文案有足够横向空间 */
.msg {
  max-width: 96%;
  border-radius: 10px;
  padding: 12px 16px;
  border: 1px solid var(--line);
}

.msg--user {
  align-self: flex-end;
  max-width: 72%;
  background: var(--primary-soft);
  border-color: transparent;
}

.msg--assistant {
  align-self: flex-start;
  background: #fff;
}

.msg--error {
  background: var(--danger-soft);
  border-color: #f5c2bd;
  color: var(--danger);
}

.msg__meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
  font-size: 12px;
}

.warnbox {
  margin-top: 8px;
  padding: 6px 8px;
  border-radius: 6px;
  background: var(--warn-soft);
  color: var(--warn);
  font-size: 12px;
}

.thinking {
  margin-top: 8px;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 6px 10px;
  background: #fafbfc;
}

.thinking__toggle {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: transparent;
  border: none;
  padding: 0;
  color: var(--muted);
  font-size: 12px;
  cursor: pointer;
}

.thinking__toggle:hover {
  color: var(--primary);
}

.thinking__list {
  margin: 6px 0 0;
  padding-left: 16px;
  font-size: 12px;
  color: var(--muted);
  line-height: 1.7;
}

.thinking__list li {
  display: flex;
  gap: 8px;
  justify-content: space-between;
}

.thinking__retry {
  margin-top: 8px;
  font-size: 12px;
}

.evidence {
  margin: 8px 0 0;
  padding-left: 16px;
  font-size: 12px;
}

.evidence li {
  margin-bottom: 6px;
}

.evidence__src {
  font-family: ui-monospace, "Cascadia Code", Consolas, monospace;
  color: var(--primary);
}

.chat__input {
  border-top: 1px solid var(--line);
  padding: 12px 24px 14px;
  flex-shrink: 0;
}

.chat__input textarea {
  width: 100%;
  resize: vertical;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 10px 12px;
  font: inherit;
  outline: none;
}

.chat__input textarea:focus {
  border-color: var(--primary);
}

.chat__tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--muted);
}

.chat__tools label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  cursor: pointer;
}

/* 任务队列区：固定在输入框上方，不占用消息流空间 */
.chat__tasks {
  margin-bottom: 8px;
  padding: 8px 10px;
  border: 1px solid rgba(245, 158, 11, 0.35);
  border-radius: 10px;
  background: #fffdf6;
}

.chat__tasks-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--muted);
}

.chat__tasks-list {
  margin: 6px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.chat__tasks-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 8px;
  border-radius: 8px;
  background: #fff;
  border: 1px solid var(--line);
}

.chat__tasks-item--editing {
  border-color: var(--primary);
  background: var(--primary-soft);
}

.chat__tasks-text {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat__tasks-note {
  flex-shrink: 0;
  font-size: 11px;
}

.chat__tasks-ops {
  display: flex;
  gap: 6px;
  flex-shrink: 0;
}

.op {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--line);
  background: #fff;
  border-radius: 8px;
  padding: 3px 9px;
  font-size: 12px;
  color: var(--muted);
  cursor: pointer;
  transition: color 0.12s, border-color 0.12s, background 0.12s;
}

.op svg {
  width: 13px;
  height: 13px;
}

.op:hover {
  color: var(--primary);
  border-color: var(--primary);
  background: var(--primary-soft);
}

.op--primary {
  color: var(--primary);
  border-color: var(--primary);
}

.op--danger:hover {
  color: var(--danger);
  border-color: var(--danger);
  background: var(--danger-soft);
}

.op:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.chat__actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  margin-top: 8px;
  font-size: 12px;
}

.chat__buttons {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.chat__actions button {
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 8px;
  padding: 7px 20px;
}

/* 停止态主按钮：白底红字描边，与发送共用同一位置 */
.stop-btn {
  background: #fff !important;
  color: var(--danger) !important;
  border: 1px solid var(--danger) !important;
}

.chat__actions button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

/* 助手回复按 Markdown 渲染（结构化拆解等）：表格横向可滚动，避免 88% 气泡被撑破 */
.msg__body.md {
  white-space: normal;
  word-break: break-word;
  line-height: 1.7;
  font-size: 13px;
}

.msg__body.md :deep(h2) {
  font-size: 14px;
  font-weight: 600;
  margin: 8px 0 6px;
  color: var(--primary);
}

.msg__body.md :deep(h3) {
  font-size: 13px;
  font-weight: 600;
  margin: 6px 0 4px;
}

.msg__body.md :deep(p) {
  margin: 4px 0;
}

.msg__body.md :deep(ul),
.msg__body.md :deep(ol) {
  margin: 4px 0;
  padding-left: 20px;
}

.msg__body.md :deep(blockquote) {
  margin: 6px 0;
  padding: 4px 10px;
  border-left: 3px solid var(--primary);
  background: var(--primary-soft);
  color: var(--muted);
  border-radius: 4px;
}

.msg__body.md :deep(table) {
  border-collapse: collapse;
  width: 100%;
  margin: 8px 0;
  font-size: 12px;
  display: block;
  overflow-x: auto;
  max-width: 100%;
}

.msg__body.md :deep(thead th),
.msg__body.md :deep(tbody td) {
  border: 1px solid var(--line);
  padding: 6px 8px;
  text-align: left;
  vertical-align: top;
  min-width: 72px;
}

.msg__body.md :deep(thead th) {
  background: var(--warn-soft);
  font-weight: 600;
  white-space: nowrap;
}

.msg__body.md :deep(tbody tr:nth-child(even)) {
  background: #fafbfc;
}
</style>
