export interface Evidence {
  source: string
  line: number
  ts: string
  snippet: string
  masked: boolean
}

export interface Action {
  description: string
  risk: 'LOW' | 'MEDIUM' | 'HIGH'
  needsApproval: boolean
}

export interface Usage {
  promptTokens: number
  completionTokens: number
  latencyMs: number
  model: string
}

export type TurnStatus = 'IN_PROGRESS' | 'NEEDS_CLARIFICATION' | 'COMPLETED' | 'DEGRADED' | 'CANCELLED'

export interface Clarification {
  fields: string[]
  prompt: string
}

export interface ChatResponse {
  sessionId: string
  taskId: string
  text: string
  evidence: Evidence[]
  confidence: 'HIGH' | 'MEDIUM' | 'LOW'
  actions: Action[]
  usage: Usage
  degraded: boolean
  degradeReason: string | null
  /** 可选：本轮阶段，缺失时按 COMPLETED 处理 */
  status?: TurnStatus
  /** 可选：用户能看懂的动作摘要 */
  steps?: string[]
  /** 可选：需要补充的信息 */
  clarification?: Clarification | null
  /** 可选：本轮长期记忆变更摘要；无变更时可能缺省或为空数组 */
  memoryChanges?: MemoryChange[]
}

/** 长期记忆单条事实 */
export interface UserProfileMemoryFact {
  field: string
  label: string
  value: string
  updatedAt: string
}

/** 长期记忆快照（GET /profile/memory 与删除后返回的同一结构） */
export interface UserProfileMemorySnapshot {
  enabled: boolean
  anonymous: boolean
  facts: UserProfileMemoryFact[]
  updatedAt: string | null
}

/** 记忆变更动作 */
export type MemoryChangeAction = 'SAVED' | 'UPDATED' | 'DELETED' | 'CLEARED'

/** 对话响应携带的记忆变更条目；删除/清空不回传旧值 */
export interface MemoryChange {
  action: MemoryChangeAction
  field?: string | null
  label: string
  newValue?: string | null
}

/** 一轮对话中实时推送的用户可见思考阶段 */
export interface ThinkingStep {
  seq: number
  phase: 'UNDERSTAND' | 'PLAN' | 'ACT' | 'OBSERVE' | 'ANSWER' | string
  summary: string
  elapsedMs: number
}

export interface StreamErrorFrame {
  message: string
  traceId?: string
}

/** 助手正文增量帧：reset=true 表示丢弃本轮已显示的过渡文本。 */
export interface TextDeltaFrame {
  delta: string
  reset?: boolean
}

export interface InterjectionAcceptedFrame {
  seq: number
  input?: string
  state?: string
}

export interface InterjectionAppliedFrame {
  seq: number
  state?: string
  checkpoint?: string
}

export interface CancelledFrame {
  reason: string
  traceId?: string
  writeOccurred?: boolean
  steps?: string[]
  partialText?: string
}

export type ChatStreamEvent =
  | { event: 'thinking'; data: ThinkingStep }
  | { event: 'text-delta'; data: TextDeltaFrame }
  | { event: 'interjection-accepted'; data: InterjectionAcceptedFrame }
  | { event: 'interjection-applied'; data: InterjectionAppliedFrame }
  | { event: 'cancelled'; data: CancelledFrame }
  | { event: 'result'; data: ChatResponse }
  | { event: 'error'; data: StreamErrorFrame }

/** 历史会话摘要（侧栏列表） */
export interface ConversationSummary {
  sessionId: string
  title: string
  createdAt: number
  updatedAt: number
  turnCount: number
  lastSnippet: string
}

export interface ConversationPage {
  items: ConversationSummary[]
  /** false 表示历史暂不可用，界面只提示不报错 */
  available: boolean
  nextBefore: number | null
}

export interface ConversationAssistant {
  text: string
  status: TurnStatus
  confidence: 'HIGH' | 'MEDIUM' | 'LOW'
  steps: string[]
  evidence: Evidence[]
  actions: Action[]
  clarification: Clarification | null
  degraded: boolean
  degradeReason: string | null
}

export interface ConversationTurn {
  ts: number
  user: string
  assistant: ConversationAssistant
  /** 该轮用户消息携带的附件；旧数据可能缺省或为空数组 */
  attachments?: ConversationAttachment[]
}

/** 附件引用：上传回执与对话请求里携带的附件元数据 */
export interface AttachmentRef {
  attachmentId: string
  fileName: string
  contentType: string
}

/** 附件上传成功回执 */
export interface AttachmentUploadResult extends AttachmentRef {
  size: number
  /** 可访问地址（相对应用根路径） */
  url: string
}

/** 历史轮次中的附件视图：available=false 表示附件已过期，前端显示占位提示 */
export interface ConversationAttachment extends AttachmentRef {
  available: boolean
  url: string | null
}

export interface ConversationDetail {
  sessionId: string
  title: string
  createdAt: number
  updatedAt: number
  turnCount: number
  turns: ConversationTurn[]
}

export interface ToolInfo {
  name: string
  permission: string
  timeoutSeconds: number
  maxResultBytes: number
  description: string
}

export interface HealthSummary {
  env: string
  modelProvider: string
  sessionStore: string
  toolCount: number
  guardDefaultClass: string
}
