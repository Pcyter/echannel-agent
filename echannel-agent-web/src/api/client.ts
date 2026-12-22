import { http } from './http'
import type {
  ApprovalView,
  ChatResponse,
  HealthSummary,
  ToolInfo
} from '../types'

// V1.4：Agent 控制台请求固定经后端网关（/api/agent 前缀，网关剥离后转发到 :8081）
// 统一走 http.ts 出口：超时 / traceId / ApiError 与错误气泡展示与 RDMP 请求一致
const BASE = (import.meta.env.VITE_API_BASE as string) ?? '/api/agent/api/v1'

interface RequestOptions {
  method?: string
  body?: unknown
  /** 单请求超时覆盖；chat 用 180_000 适配 LLM 长耗时 */
  timeoutMs?: number
}

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  return http<T>(`${BASE}${path}`, {
    method: options.method,
    body: options.body,
    userId: 'web-console',
    timeoutMs: options.timeoutMs
  })
}

export const api = {
  chat(sessionId: string, input: string, allowedTools: string[] = []): Promise<ChatResponse> {
    return request<ChatResponse>('/chat', {
      method: 'POST',
      body: { sessionId, input, allowedTools },
      timeoutMs: 180_000
    })
  },

  summary(): Promise<HealthSummary> {
    return request<HealthSummary>('/admin/health/summary')
  },

  tools(): Promise<ToolInfo[]> {
    return request<ToolInfo[]>('/admin/tools')
  },

  approvals(): Promise<ApprovalView[]> {
    return request<ApprovalView[]>('/admin/approvals')
  },

  decide(id: string, state: 'APPROVED' | 'REJECTED'): Promise<ApprovalView> {
    return request<ApprovalView>(`/admin/approvals/${id}/decide`, {
      method: 'POST',
      body: { state, decidedBy: 'web-console', comment: '控制台操作' }
    })
  },

  ping(): Promise<Record<string, unknown>> {
    return request<Record<string, unknown>>('/admin/model/ping')
  }
}
