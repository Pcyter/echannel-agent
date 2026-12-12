export interface ApiResponse<T> {
  code: number
  message: string
  data: T
  traceId: string
}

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
  pendingApprovals: number
  guardDefaultClass: string
}

export interface ApprovalView {
  id: string
  taskId: string
  action: string
  risk: string
  state: string
  requester: string
  createdAt: string
  expireAt: string
  decidedAt: string | null
  decidedBy: string | null
  comment: string | null
}
