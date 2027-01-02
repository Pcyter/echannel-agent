<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import ConversationSidebar from './ConversationSidebar.vue'
import MemoryChangeCard from './MemoryChangeCard.vue'
import UserMemoryPanel from './UserMemoryPanel.vue'
import SkillDraftCard from './SkillDraftCard.vue'
import type { SkillDraft } from './SkillDraftCard.vue'
import { api, newTaskId, uploadAttachment } from '../api/client'
import { deleteSkill, forkSkill, setSkillEnabled, uploadSkill } from '../api/skills'
import { AGUI_EVENTS, aguiStream, extractInterrupt, newAguiThreadId } from '../api/agui'
import { ApiError, newTraceId } from '../api/http'
import type { AguiEvent, AguiInterrupt, AguiResume } from '../api/agui'
import type { StreamHandle } from '../api/http'
import type {
  AttachmentRef,
  ChatResponse,
  ConversationAssistant,
  ConversationDetail,
  ConversationSummary,
  MemoryChange,
  ThinkingStep
} from '../types'

/**
 * 对话面板（ADR 后续调整）：内嵌于右侧 AI 抽屉，不再与运行状态/工具清单同屏。
 * 会话历史收进「历史」按钮，点开才浮出（不常驻占宽），组件本身仍复用 ConversationSidebar。
 */

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })
const emit = defineEmits<{
  (e: 'close'): void
  (e: 'memory-changed'): void
}>()

interface RetryContext {
  input: string
  traceId: string
  taskId: string
  /** 本轮携带的附件引用；重试/重发时原样带上 */
  attachments?: AttachmentRef[]
}

/** 对话附件展示条目：输入区待发送附件与消息气泡中的附件共用同一结构 */
interface ItemAttachment {
  localId: number
  attachmentId: string
  fileName: string
  contentType: string
  /** 图片预览地址（本地 object URL，或历史回填时按附件标识拉取的 blob URL） */
  previewUrl?: string
  /** 历史回填时附件已过期不可读，展示占位提示 */
  available?: boolean
  /** 正在上传占位 */
  uploading?: boolean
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
  /** 本轮长期记忆变更；仅实时对话/同步回退填充，历史回填不生成 */
  memoryChanges?: MemoryChange[]
  /** 用户消息携带的附件（图片缩略图 / 文档文件名 / 过期占位） */
  attachments?: ItemAttachment[]
  /** 技能卡片（任务 5.3）：草稿待确认或安装/fork 回执，随消息流渲染 */
  skillCard?: { draft: SkillDraft; mode: 'draft' | 'card' }
}

/** AG-UI 事件流开关：默认关闭保持既有 SSE 契约；开启后走独立运行时 :8082 */
const aguiEnabled = import.meta.env.VITE_AGUI_ENABLED === 'true'

const MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024
const MAX_ATTACHMENTS = 5
const ALLOWED_ATTACHMENT_EXTENSIONS = ['png', 'jpg', 'jpeg', 'webp', 'pdf', 'txt', 'md']
const ATTACHMENT_ACCEPT = '.png,.jpg,.jpeg,.webp,.pdf,.txt,.md'

let seq = 0
let attachmentLocalSeq = 0
const sessionId = ref(newTrace())
const input = ref('')
const pendingAttachments = ref<ItemAttachment[]>([])
const attachmentError = ref('')
const fileInputRef = ref<HTMLInputElement | null>(null)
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
/** 技能管理写授权（任务 5.4）：与 RDMP 写工具独立勾选，无全选联动 */
const skillManageTools = [
  { value: 'user_skill_manage', label: '允许管理我的技能（新建/修改/删除/fork）' }
]
const examples = ['你能做什么？', '帮我查一下最近的需求', '帮我建一条需求']

// ---- 技能对话内安装（任务 5.2/5.3，design.md D2 路径 A/B）----
const SKILL_UPLOAD_ACCEPT = '.md,.markdown,.zip'
const MAX_SKILL_BYTES = 10 * 1024 * 1024
const skillFileInputRef = ref<HTMLInputElement | null>(null)
const skillUploading = ref(false)
const skillError = ref('')
const skillDragging = ref(false)

function skillExtension(name: string): string {
  const dot = name.lastIndexOf('.')
  return dot >= 0 ? name.slice(dot + 1).toLowerCase() : ''
}

function validateSkillFile(file: File): string | null {
  const ext = skillExtension(file.name)
  if (ext !== 'md' && ext !== 'markdown' && ext !== 'zip') {
    return '仅支持 .md 单文件或 .zip 技能包'
  }
  if (file.size > MAX_SKILL_BYTES) {
    return '技能包超过大小上限（10 MB）'
  }
  return null
}

/** 技能卡片随消息流渲染的回执（不自动调用模型写工具，design.md D2-A.4）。 */
function pushSkillReceipt(draft: SkillDraft, text: string): void {
  items.value.push({
    id: ++seq,
    role: 'assistant',
    text,
    thinking: [],
    thinkingOpen: false,
    skillCard: { draft, mode: 'card' }
  })
  void scrollToBottom(true)
}

/** 上传技能包；409 同名弹覆盖确认后带 overwrite=true 重放。 */
async function uploadSkillPackage(file: File, overwrite: boolean): Promise<void> {
  skillError.value = ''
  const invalid = validateSkillFile(file)
  if (invalid) {
    skillError.value = invalid
    return
  }
  skillUploading.value = true
  try {
    const result = await uploadSkill(file, overwrite)
    pushSkillReceipt(
      {
        name: result.name,
        description: result.description,
        resourcePaths: [],
        source: 'PERSONAL',
        enabled: true
      },
      `已${result.overwritten ? '覆盖安装' : '安装'}技能「${result.name}」，下一轮对话生效。`
    )
  } catch (e) {
    if (e instanceof ApiError && e.code === 409) {
      if (window.confirm(`${e.message}\n\n是否覆盖？`)) {
        await uploadSkillPackage(file, true)
      }
      return
    }
    skillError.value = e instanceof Error ? e.message : '技能上传失败，请稍后重试'
  } finally {
    skillUploading.value = false
  }
}

function onPickSkillFiles(event: Event): void {
  const target = event.target as HTMLInputElement
  const files = Array.from(target.files ?? [])
  target.value = ''
  if (files.length > 0) {
    void uploadSkillPackage(files[0], false)
  }
}

function onDropSkillFiles(event: DragEvent): void {
  skillDragging.value = false
  const file = event.dataTransfer?.files?.[0]
  if (file) {
    void uploadSkillPackage(file, false)
  }
}

/**
 * 路径 B（对话式生成）：助手回复含 SKILL.md 草案（带 name/description frontmatter 的围栏块）
 * 时自动挂草稿卡片，确认保存才产生写请求；未确认不落盘。
 */
function maybeAttachSkillDraft(item: Item): void {
  if (item.role !== 'assistant' || item.error || item.skillCard || item.fromHistory) {
    return
  }
  const match = /```[a-zA-Z]*\n(---\n[\s\S]*?```)/.exec(item.text)
  const body = match?.[1]?.replace(/```\s*$/, '')
  if (!body || !/^---\s*\n/.test(body)) {
    return
  }
  const name = /^name:\s*(.+)\s*$/m.exec(body)?.[1]?.trim()
  const description = /^description:\s*(.+)\s*$/m.exec(body)?.[1]?.trim()
  if (!name || !description) {
    return
  }
  item.skillCard = {
    draft: { name, description, content: body, resourcePaths: [], source: 'PERSONAL' },
    mode: 'draft'
  }
}

/** 确认保存草稿：本轮 allowedTools 显式带 user_skill_manage，经 /chat/stream 提交模型落盘。 */
async function confirmSkillDraft(item: Item): Promise<void> {
  if (loading.value || !item.skillCard) {
    return
  }
  const draft = item.skillCard.draft
  if (!authorizedTools.value.includes('user_skill_manage')) {
    authorizedTools.value = [...authorizedTools.value, 'user_skill_manage']
  }
  item.skillCard = undefined
  await runTurn(
    `请将以下技能保存为我的个人技能（name=${draft.name}）：\n\`\`\`markdown\n${draft.content ?? ''}\n\`\`\``,
    authorizedTools.value
  )
}

function cancelSkillDraft(item: Item): void {
  item.skillCard = undefined
}

async function onSkillCardToggle(item: Item): Promise<void> {
  const draft = item.skillCard?.draft
  if (!draft || draft.source === 'GLOBAL') {
    return
  }
  try {
    const next = draft.enabled === false
    await setSkillEnabled(draft.name, next)
    draft.enabled = next
    item.text = `技能「${draft.name}」已${next ? '启用' : '停用'}。`
  } catch (e) {
    item.error = true
    item.text = e instanceof Error ? e.message : '操作失败，请稍后重试'
  }
}

async function onSkillCardRemove(item: Item): Promise<void> {
  const draft = item.skillCard?.draft
  if (!draft || draft.source === 'GLOBAL') {
    return
  }
  if (!window.confirm(`确认删除技能「${draft.name}」？（移入回收站）`)) {
    return
  }
  try {
    await deleteSkill(draft.name)
    item.skillCard = undefined
    item.text = `技能「${draft.name}」已删除。`
  } catch (e) {
    item.error = true
    item.text = e instanceof Error ? e.message : '删除失败，请稍后重试'
  }
}

/** fork 全局技能（REST 显式动作，不占用对话写授权）；全局原版保留。 */
async function onSkillCardFork(item: Item): Promise<void> {
  const draft = item.skillCard?.draft
  if (!draft || draft.source !== 'GLOBAL') {
    return
  }
  try {
    const result = await forkSkill(draft.name)
    item.skillCard = undefined
    pushSkillReceipt(
      { ...draft, source: 'PERSONAL', enabled: true },
      result.message || `已 fork 为个人技能：${result.name}`
    )
  } catch (e) {
    item.error = true
    item.text = e instanceof Error ? e.message : 'fork 失败，请稍后重试'
  }
}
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

function isImageAttachment(contentType: string): boolean {
  return (contentType || '').toLowerCase().startsWith('image/')
}

function attachmentExtension(name: string): string {
  const dot = name.lastIndexOf('.')
  return dot >= 0 ? name.slice(dot + 1).toLowerCase() : ''
}

function validateAttachment(file: File): string | null {
  if (!ALLOWED_ATTACHMENT_EXTENSIONS.includes(attachmentExtension(file.name))) {
    return '不支持的文件类型，仅支持图片（PNG/JPG/WEBP）与文档（PDF/TXT/MD）'
  }
  if (file.size > MAX_ATTACHMENT_BYTES) {
    return '文件超过大小上限（10 MB）'
  }
  return null
}

/** 图片压缩：最长边 ≤ 2048px、JPEG 质量 0.85；非图片或压缩失败返回原文件。 */
async function compressImage(file: File): Promise<File> {
  if (!isImageAttachment(file.type)) {
    return file
  }
  try {
    const bitmap = await createImageBitmap(file)
    const maxEdge = 2048
    const scale = Math.min(1, maxEdge / Math.max(bitmap.width, bitmap.height))
    const width = Math.max(1, Math.round(bitmap.width * scale))
    const height = Math.max(1, Math.round(bitmap.height * scale))
    const canvas = document.createElement('canvas')
    canvas.width = width
    canvas.height = height
    const ctx = canvas.getContext('2d')
    if (!ctx) {
      bitmap.close()
      return file
    }
    // JPEG 不支持透明通道：先铺白底避免透明区域变黑
    ctx.fillStyle = '#fff'
    ctx.fillRect(0, 0, width, height)
    ctx.drawImage(bitmap, 0, 0, width, height)
    bitmap.close()
    const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.85))
    if (!blob) {
      return file
    }
    const baseName = file.name.replace(/\.[^.]+$/, '') || 'image'
    return new File([blob], `${baseName}.jpg`, { type: 'image/jpeg' })
  } catch {
    return file
  }
}

/** 校验、压缩并上传附件；上传成功后回填 attachmentId 与预览地址。 */
async function addFiles(files: File[]) {
  attachmentError.value = ''
  for (const raw of files) {
    if (pendingAttachments.value.length >= MAX_ATTACHMENTS) {
      attachmentError.value = `单轮最多添加 ${MAX_ATTACHMENTS} 个附件`
      break
    }
    const invalid = validateAttachment(raw)
    if (invalid) {
      attachmentError.value = invalid
      continue
    }
    const localId = ++attachmentLocalSeq
    const entry: ItemAttachment = {
      localId,
      attachmentId: '',
      fileName: raw.name,
      contentType: raw.type || 'application/octet-stream',
      previewUrl: URL.createObjectURL(raw),
      uploading: true
    }
    pendingAttachments.value.push(entry)
    const target = pendingAttachments.value[pendingAttachments.value.length - 1]
    try {
      const compressed = await compressImage(raw)
      target.contentType = compressed.type || raw.type || target.contentType
      if (isImageAttachment(target.contentType)) {
        if (raw.type !== compressed.type || raw.size !== compressed.size) {
          if (target.previewUrl?.startsWith('blob:')) URL.revokeObjectURL(target.previewUrl)
          target.previewUrl = URL.createObjectURL(compressed)
        }
      }
      const result = await uploadAttachment(compressed)
      target.attachmentId = result.attachmentId
      target.fileName = result.fileName || target.fileName
      target.contentType = result.contentType || target.contentType
      target.uploading = false
    } catch (e) {
      const index = pendingAttachments.value.findIndex(a => a.localId === localId)
      if (index >= 0) {
        pendingAttachments.value.splice(index, 1)
      }
      if (target.previewUrl?.startsWith('blob:')) {
        URL.revokeObjectURL(target.previewUrl)
      }
      attachmentError.value = e instanceof Error ? e.message : '附件上传失败，请稍后重试'
    }
  }
}

function removePendingAttachment(localId: number) {
  const index = pendingAttachments.value.findIndex(a => a.localId === localId)
  if (index < 0) {
    return
  }
  const [removed] = pendingAttachments.value.splice(index, 1)
  if (removed.previewUrl?.startsWith('blob:')) {
    URL.revokeObjectURL(removed.previewUrl)
  }
  attachmentError.value = ''
}

function onPaste(event: ClipboardEvent) {
  const files: File[] = []
  const items = event.clipboardData?.items
  if (items) {
    for (const item of Array.from(items)) {
      if (item.kind === 'file' && item.type.startsWith('image/')) {
        const file = item.getAsFile()
        if (file) {
          files.push(file)
        }
      }
    }
  }
  if (files.length > 0) {
    event.preventDefault()
    void addFiles(files)
  }
}

function onPickFiles(event: Event) {
  const target = event.target as HTMLInputElement
  const files = Array.from(target.files ?? [])
  target.value = ''
  if (files.length > 0) {
    void addFiles(files)
  }
}

const canSend = computed(() => {
  if (pendingAttachments.value.some(a => a.uploading)) {
    return false
  }
  const hasAttachment = pendingAttachments.value.some(a => Boolean(a.attachmentId))
  return input.value.trim().length > 0 || hasAttachment
})

/** 历史回填后按附件标识拉取图片预览；拉取失败视为附件已过期，显示占位提示。 */
async function hydrateAttachmentPreviews() {
  for (const item of items.value) {
    if (!item.attachments?.length) {
      continue
    }
    for (const attachment of item.attachments) {
      if (attachment.available === false || attachment.previewUrl || !isImageAttachment(attachment.contentType)) {
        continue
      }
      try {
        const blob = await api.fetchAttachmentBlob(attachment.attachmentId)
        attachment.previewUrl = URL.createObjectURL(blob)
      } catch {
        attachment.available = false
      }
    }
  }
}

function attachmentRefsOf(list: ItemAttachment[]): AttachmentRef[] {
  return list
    .filter(a => Boolean(a.attachmentId))
    .map(a => ({ attachmentId: a.attachmentId, fileName: a.fileName, contentType: a.contentType }))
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
    const attachments: ItemAttachment[] = (turn.attachments ?? []).map(att => ({
      localId: ++attachmentLocalSeq,
      attachmentId: att.attachmentId,
      fileName: att.fileName,
      contentType: att.contentType,
      available: att.available
    }))
    mapped.push({
      id: ++seq,
      role: 'user',
      text: turn.user,
      thinking: [],
      thinkingOpen: false,
      attachments: attachments.length > 0 ? attachments : undefined
    })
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
    void hydrateAttachmentPreviews()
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
  item.memoryChanges = Array.isArray(data.memoryChanges) ? data.memoryChanges : []
  if (item.thinking.length === 0) {
    item.thinking = stepsOf(data.steps)
  }
  // 思考完成后自动收起，最终结果留在对话区
  item.thinkingOpen = false
  if (item.memoryChanges.length > 0) {
    emit('memory-changed')
  }
  refreshHistory()
}

/** 卡片内删除成功后通知父级刷新记忆面板。 */
function onMemoryDeleted() {
  emit('memory-changed')
}

/** 抽屉没有右侧常驻面板，使用 ChatPanel 内弹层展示完整记忆；整页模式也可直接打开。 */
const memoryDrawerOpen = ref(false)

function openMemoryPanel() {
  memoryDrawerOpen.value = true
}

function onInlineMemoryChanged() {
  emit('memory-changed')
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

async function runTurn(text: string, allowed: string[], reuse?: RetryContext,
                       existingUserItem?: Item, turnAttachments: ItemAttachment[] = []) {
  const traceId = reuse?.traceId ?? newTraceId()
  const taskId = reuse?.taskId ?? newTaskId()
  const effectiveAttachments: ItemAttachment[] = turnAttachments.length > 0
    ? turnAttachments
    : (reuse?.attachments ?? []).map(att => ({
        localId: ++attachmentLocalSeq,
        attachmentId: att.attachmentId,
        fileName: att.fileName,
        contentType: att.contentType
      }))
  const attachmentRefs = attachmentRefsOf(effectiveAttachments)
  if (!reuse && !existingUserItem) {
    items.value.push({
      id: ++seq,
      role: 'user',
      text,
      thinking: [],
      thinkingOpen: false,
      attachments: effectiveAttachments.length > 0
        ? effectiveAttachments.map(att => ({ ...att, uploading: false }))
        : undefined
    })
  }
  const item: Item = {
    id: ++seq,
    role: 'assistant',
    text: '',
    thinking: [],
    thinkingOpen: true,
    retry: {
      input: text,
      traceId,
      taskId,
      attachments: attachmentRefs.length > 0 ? attachmentRefs : undefined
    }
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
    }, attachmentRefs)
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
        const data = await api.chat(sessionId.value, text, allowed, traceId, taskId, attachmentRefs)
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
    maybeAttachSkillDraft(item)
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
      const changes = event.outcome?.memoryChanges
      if (Array.isArray(changes)) {
        item.memoryChanges = changes
        if (changes.length > 0) {
          emit('memory-changed')
        }
      }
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
  item.memoryChanges = undefined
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
  if (pendingAttachments.value.some(a => a.uploading)) {
    return
  }
  const turnAttachments = pendingAttachments.value
    .filter(a => Boolean(a.attachmentId))
    .map(a => ({ ...a, uploading: false }))
  const hasAttachments = turnAttachments.length > 0
  if (!text && !hasAttachments) {
    return
  }
  // 输入框正承载排队消息修改：Enter 视为确认，不发送新消息
  if (editingQueuedId.value != null) {
    commitEditQueued()
    return
  }
  if (loading.value) {
    if (hasAttachments) {
      attachmentError.value = '生成中暂不能发送附件，请等本轮结束后再发送'
      return
    }
    if (!text) {
      return
    }
    enqueueFollowUp(text)
    return
  }
  if (hasAttachments) {
    pendingAttachments.value = []
    attachmentError.value = ''
  }
  await runTurn(text, authorizedTools.value, undefined, undefined, turnAttachments)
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
        <button class="ghost" type="button" title="查看当前账号的长期记忆" @click="openMemoryPanel">长期记忆</button>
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
            <div v-if="item.attachments?.length" class="msg__attachments">
              <div v-for="att in item.attachments" :key="att.localId" class="msg__attachment">
                <template v-if="att.available === false">
                  <span class="tag tag--warn">附件已过期</span>
                  <span class="msg__attachment-name">{{ att.fileName }}</span>
                </template>
                <template v-else-if="isImageAttachment(att.contentType)">
                  <img
                    v-if="att.previewUrl"
                    :src="att.previewUrl"
                    class="msg__attachment-thumb"
                    :alt="att.fileName"
                  />
                  <span class="msg__attachment-name">{{ att.fileName }}</span>
                </template>
                <template v-else>
                  <span class="tag">文档</span>
                  <span class="msg__attachment-name">{{ att.fileName }}</span>
                </template>
              </div>
            </div>

            <div
              v-if="item.role === 'assistant' && !item.error"
              class="msg__body md"
              v-html="renderMarkdown(item.text)"
            ></div>
            <div v-else class="msg__body pre">{{ item.text }}</div>

            <SkillDraftCard
              v-if="item.skillCard"
              :skill="item.skillCard.draft"
              :mode="item.skillCard.mode"
              :busy="loading"
              @save="confirmSkillDraft(item)"
              @cancel="cancelSkillDraft(item)"
              @toggle="onSkillCardToggle(item)"
              @remove="onSkillCardRemove(item)"
              @fork="onSkillCardFork(item)"
            />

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

            <MemoryChangeCard
              v-if="item.memoryChanges?.length"
              :changes="item.memoryChanges"
              @deleted="onMemoryDeleted"
            />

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
          <div v-if="pendingAttachments.length || attachmentError" class="chat__attachments">
            <div
              v-for="att in pendingAttachments"
              :key="att.localId"
              class="chat__attachment"
              :title="att.fileName"
            >
              <img
                v-if="isImageAttachment(att.contentType) && att.previewUrl"
                :src="att.previewUrl"
                class="chat__attachment-thumb"
                :alt="att.fileName"
              />
              <span v-else class="chat__attachment-file">{{ att.fileName }}</span>
              <span v-if="att.uploading" class="muted">上传中…</span>
              <button
                type="button"
                class="chat__attachment-remove"
                title="移除附件"
                @click="removePendingAttachment(att.localId)"
              >×</button>
            </div>
            <span v-if="attachmentError" class="chat__attachment-error">{{ attachmentError }}</span>
          </div>
          <textarea
            v-model="input"
            rows="2"
            :placeholder="editingQueuedId != null
              ? '正在修改排队消息：Enter 确认，Esc 取消'
              : loading
                ? '生成中，直接发送将加入队列'
                : '输入消息，Enter 发送，Shift+Enter 换行（可粘贴图片或上传附件）'"
            @keydown="onKeydown"
            @paste="onPaste"
          ></textarea>
          <div v-if="skillUploading || skillError || skillDragging" class="chat__skills">
            <span v-if="skillUploading" class="muted">技能包上传中…</span>
            <span v-if="skillDragging && !skillError" class="muted">松开鼠标完成技能包上传</span>
            <span v-if="skillError" class="chat__attachment-error">{{ skillError }}</span>
          </div>
          <div class="chat__tools">
            <span>写授权：</span>
            <label v-for="tool in writeTools" :key="tool.value">
              <input v-model="authorizedTools" type="checkbox" :value="tool.value" /> {{ tool.label }}
            </label>
            <label v-for="tool in skillManageTools" :key="tool.value" class="chat__tool-skill">
              <input v-model="authorizedTools" type="checkbox" :value="tool.value" /> {{ tool.label }}
            </label>
          </div>
          <div
            class="chat__actions"
            @dragover.prevent="skillDragging = true"
            @dragleave="skillDragging = false"
            @drop.prevent="onDropSkillFiles"
          >
            <div class="chat__buttons">
              <input
                ref="fileInputRef"
                type="file"
                class="chat__file"
                :accept="ATTACHMENT_ACCEPT"
                multiple
                @change="onPickFiles"
              />
              <button
                type="button"
                class="ghost"
                :disabled="loading || pendingAttachments.length >= MAX_ATTACHMENTS"
                title="上传图片或文档附件"
                @click="fileInputRef?.click()"
              >附件</button>
              <input
                ref="skillFileInputRef"
                type="file"
                class="chat__file"
                :accept="SKILL_UPLOAD_ACCEPT"
                @change="onPickSkillFiles"
              />
              <button
                type="button"
                class="ghost"
                :disabled="loading || skillUploading"
                title="上传技能包（.md 或 .zip），拖拽到此处也可上传"
                @click="skillFileInputRef?.click()"
              >技能</button>
              <button
                v-if="loading"
                type="button"
                class="stop-btn"
                title="停止当前生成"
                :disabled="aguiEnabled"
                @click="stopTurn"
              >停止</button>
              <button v-else type="button" :disabled="!canSend" @click="send">发送</button>
            </div>
          </div>
        </footer>
      </div>
    </div>
  </section>

  <el-drawer
    v-model="memoryDrawerOpen"
    title="我的长期记忆"
    size="min(400px, 92vw)"
    append-to-body
    destroy-on-close
  >
    <UserMemoryPanel @changed="onInlineMemoryChanged" />
  </el-drawer>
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

.chat__attachments {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.chat__attachment {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 6px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #f8fafc;
  font-size: 12px;
  max-width: 240px;
}

.chat__attachment-thumb {
  width: 44px;
  height: 44px;
  object-fit: cover;
  border-radius: 6px;
  border: 1px solid var(--line);
}

.chat__attachment-file {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat__attachment-remove {
  border: none;
  background: transparent;
  cursor: pointer;
  color: var(--muted);
  font-size: 15px;
  line-height: 1;
  padding: 0 2px;
}

.chat__attachment-remove:hover {
  color: #dc2626;
}

.chat__attachment-error {
  color: #b45309;
  font-size: 12px;
}

.chat__skills {
  display: flex;
  gap: 10px;
  font-size: 12px;
}

.chat__tool-skill {
  color: #1f6f54;
}

.chat__file {
  display: none;
}

.msg__attachments {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 6px;
}

.msg__attachment {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
}

.msg__attachment-thumb {
  width: 64px;
  height: 64px;
  object-fit: cover;
  border-radius: 8px;
  border: 1px solid var(--line);
}

.msg__attachment-name {
  color: var(--muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 200px;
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
