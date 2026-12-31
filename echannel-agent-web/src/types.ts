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
