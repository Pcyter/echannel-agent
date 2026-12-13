import { gatewayUrl } from '../gateway/config'
import type {
  ApiResponse,
  ApprovalView,
  ChatResponse,
  HealthSummary,
  ToolInfo
} from '../types'

// V1.4：Agent 控制台请求固定经后端网关（/api/agent 前缀，网关剥离后转发到 :8081）
const BASE = gatewayUrl((import.meta.env.VITE_API_BASE as string) ?? '/api/agent/api/v1')

function newTraceId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID()
  }
  return `web-${Date.now()}-${Math.random().toString(16).slice(2)}`
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await fetch(`${BASE}${path}`, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      'X-Trace-Id': newTraceId(),
      'X-User-Id': 'web-console',
      ...(init.headers ?? {})
    }
  })

  const raw = await response.text()
  let body: ApiResponse<T>
  try {
    body = JSON.parse(raw) as ApiResponse<T>
  } catch {
    throw new Error(`响应不是合法 JSON（HTTP ${response.status}）`)
  }

  if (!response.ok || body.code !== 0) {
    throw new Error(body.message || `请求失败（HTTP ${response.status}）`)
  }
  return body.data
}

export const api = {
  chat(sessionId: string, input: string, allowedTools: string[] = []): Promise<ChatResponse> {
    return request<ChatResponse>('/chat', {
      method: 'POST',
      body: JSON.stringify({ sessionId, input, allowedTools })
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
      body: JSON.stringify({ state, decidedBy: 'web-console', comment: '控制台操作' })
    })
  },

  ping(): Promise<Record<string, unknown>> {
    return request<Record<string, unknown>>('/admin/model/ping')
  }
}
