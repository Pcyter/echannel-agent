<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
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
  /** 正文增量帧到达后、最终结果帧落地前为 true */
  streaming?: boolean
  /** 断流/超时错误文案；已渲染的正文增量保留在 text 中 */
  errorMessage?: string
  /** 从历史记录回填的消息不展示本轮模型用量 */
  fromHistory?: boolean
  /** 本轮思考过程；完成后自动收起，可手动展开回看 */
  thinking: ThinkingStep[]
  thinkingOpen: boolean
  /** 中断后可按同一任务标识重试，服务端幂等不重复写入 */
  retry?: RetryContext
  /** AG-UI 写操作确认中断，决策后同 threadId 带 resume[] 恢复 */
  interrupt?: AguiInterrupt | null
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
/** 抽屉里历史默认收起，点「历史」才浮出 */
const historyOpen = ref(false)
/** 当前加载阶段的最新摘要，替换静态「正在理解并处理…」 */
const loadingSummary = ref('')
const activeStream = ref<StreamHandle | null>(null)
const writeTools = [
  { value: 'rdmp_requirement_create', label: '新增需求' },
  { value: 'rdmp_requirement_approve', label: '审批需求' },
  { value: 'rdmp_requirement_reject', label: '驳回需求' }
]
const examples = ['你能做什么？', '帮我查一下最近的需求', '帮我建一条需求']
const listRef = ref<HTMLElement | null>(null)

function useExample(text: string) {
  input.value = text
}

function newTrace(): string {
  return 'sess-' + Math.random().toString(16).slice(2, 10)
}

async function scrollToBottom() {
  await nextTick()
  if (listRef.value) {
    listRef.value.scrollTop = listRef.value.scrollHeight
  }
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
  item.text = data.text
  item.meta = data
  item.streaming = false
  item.error = false
  item.errorMessage = undefined
  if (item.thinking.length === 0) {
    item.thinking = stepsOf(data.steps)
  }
  // 思考完成后自动收起，最终结果留在对话区
  item.thinkingOpen = false
  refreshHistory()
}

function applyError(item: Item, e: unknown) {
  // 保留已渲染的正文增量，错误单独展示，避免断流时清空内容
  item.errorMessage = e instanceof Error ? e.message : '请求失败'
  item.error = true
  item.streaming = false
  item.thinkingOpen = false
}

async function runTurn(text: string, allowed: string[], reuse?: RetryContext) {
  const traceId = reuse?.traceId ?? newTraceId()
  const taskId = reuse?.taskId ?? newTaskId()
  if (!reuse) {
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
  await scrollToBottom()

  let gotAnyFrame = false
  let gotResult = false
  try {
    const handle = aguiEnabled
      ? runAguiTurn(item, text, traceId, taskId, [], () => { gotAnyFrame = true }, () => { gotResult = true })
      : api.chatStream(sessionId.value, text, allowed, traceId, taskId, (event) => {
      if (event.event === 'thinking') {
        gotAnyFrame = true
        item.thinking.push(event.data)
        item.thinkingOpen = true
        loadingSummary.value = event.data.summary
        scrollToBottom()
      } else if (event.event === 'answer') {
        gotAnyFrame = true
        item.streaming = true
        item.text += event.data.delta ?? ''
        loadingSummary.value = '正在输出回复…'
        scrollToBottom()
      } else if (event.event === 'result') {
        gotResult = true
        applyResult(item, event.data)
        scrollToBottom()
      } else if (event.event === 'error') {
        gotResult = true
        applyError(item, new ApiError(-1, event.data.message || '本次未能完成，请稍后重试。', event.data.traceId ?? traceId))
      }
    })
    activeStream.value = handle
    await handle.done
    if (!gotResult) {
      throw new ApiError(-1, '连接已中断，未收到最终结果。', traceId)
    }
  } catch (e) {
    if (!gotAnyFrame && !gotResult) {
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
    loading.value = false
    loadingSummary.value = ''
    await scrollToBottom()
  }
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
    } else if (event.type === AGUI_EVENTS.TEXT_MESSAGE_CONTENT && event.delta) {
      item.streaming = true
      item.text += event.delta
      loadingSummary.value = '正在输出回复…'
      scrollToBottom()
    } else if (event.type === AGUI_EVENTS.RUN_FINISHED) {
      onResult()
      item.streaming = false
      item.error = false
      item.errorMessage = undefined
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
  item.errorMessage = undefined
  item.streaming = false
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
    await scrollToBottom()
  }
}

async function send() {
  const text = input.value.trim()
  if (!text || loading.value) {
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
  activeStream.value?.abort()
})

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
    event.preventDefault()
    send()
  }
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
  <section class="chat">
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
        <button class="icon-btn" type="button" aria-label="关闭 AI 助手" @click="emit('close')">✕</button>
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
            v-for="item in items"
            :key="item.id"
            class="msg"
            :class="[`msg--${item.role}`]"
          >
            <div
              v-if="item.role === 'assistant'"
              class="msg__body md"
              :class="{ 'msg__body--streaming': item.streaming }"
              v-html="renderMarkdown(item.text)"
            ></div>
            <div v-else class="msg__body pre">{{ item.text }}</div>
            <div v-if="item.errorMessage" class="warnbox warnbox--error">{{ item.errorMessage }}</div>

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
          <textarea
            v-model="input"
            rows="2"
            placeholder="用一句话说明你想办的事，例如「帮我查一下最近的需求」，Ctrl + Enter 发送"
            @keydown="onKeydown"
          ></textarea>
          <div class="chat__tools">
            <span>允许助手执行以下修改（默认不勾选）：</span>
            <label v-for="tool in writeTools" :key="tool.value">
              <input v-model="authorizedTools" type="checkbox" :value="tool.value" /> {{ tool.label }}
            </label>
          </div>
          <div class="chat__actions">
            <span class="muted">Ctrl + Enter</span>
            <button type="button" :disabled="loading" @click="send">发送</button>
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

.chat__actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
  font-size: 12px;
}

.chat__actions button {
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 8px;
  padding: 7px 20px;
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

/* 正文增量输出时的光标提示 */
.msg__body--streaming::after {
  content: '';
  display: inline-block;
  width: 6px;
  height: 13px;
  margin-left: 4px;
  vertical-align: -2px;
  background: var(--primary);
  animation: cursor-blink 0.8s steps(1) infinite;
}

@keyframes cursor-blink {
  50% { opacity: 0; }
}

.warnbox--error {
  background: var(--danger-soft);
  color: var(--danger);
}
</style>
