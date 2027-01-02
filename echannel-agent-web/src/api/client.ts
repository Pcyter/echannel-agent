import { http, httpStream, newTraceId } from './http'
import { getCurrentUserId } from '../auth/session'
import type { StreamHandle } from './http'
import type {
  ChatResponse,
  ChatStreamEvent,
  ConversationDetail,
  ConversationPage,
  ConversationSummary,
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
  traceId?: string
  taskId?: string
}

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  return http<T>(`${BASE}${path}`, {
    method: options.method,
    body: options.body,
    userId: getCurrentUserId(),
    traceId: options.traceId,
    taskId: options.taskId,
    timeoutMs: options.timeoutMs
  })
}

/** 生成本轮任务标识：流式与回退/重试共用，服务端据此幂等复用结果。 */
export function newTaskId(): string {
  return `task-${newTraceId()}`
}

export const api = {
  chat(sessionId: string, input: string, allowedTools: string[] = [],
       traceId?: string, taskId?: string): Promise<ChatResponse> {
    return request<ChatResponse>('/chat', {
      method: 'POST',
      body: { sessionId, input, allowedTools },
      traceId,
      taskId,
      timeoutMs: 180_000
    })
  },

  /** 流式对话：思考阶段与最终结果分帧回调，返回可取消句柄。 */
  chatStream(sessionId: string, input: string, allowedTools: string[],
             traceId: string, taskId: string,
             onEvent: (event: ChatStreamEvent) => void): StreamHandle {
    return httpStream(`${BASE}/chat/stream`, {
      method: 'POST',
      body: { sessionId, input, allowedTools },
      userId: getCurrentUserId(),
      traceId,
      taskId,
      timeoutMs: 210_000,
      onEvent: (event, data) => {
        if (event === 'thinking' || event === 'text-delta' || event === 'interjection-accepted'
          || event === 'interjection-applied' || event === 'cancelled'
          || event === 'result' || event === 'error') {
          onEvent({ event, data } as ChatStreamEvent)
        }
      }
    })
  },

  /** 运行中插话：合并进当前活动轮上下文，不新建轮次。 */
  interject(sessionId: string, taskId: string, input: string,
            traceId?: string): Promise<{ accepted: boolean; seq: number; status: string; message?: string }> {
    return request('/chat/turns/interject', {
      method: 'POST',
      body: { sessionId, taskId, input },
      traceId,
      timeoutMs: 30_000
    })
  },

  /** 显式停止活动轮：服务端推送 cancelled 终态帧，已执行写操作不回滚。 */
  cancelTurn(sessionId: string, taskId: string, reason = 'USER_STOPPED',
             traceId?: string): Promise<{ cancelled: boolean; reason: string }> {
    return request('/chat/turns/cancel', {
      method: 'POST',
      body: { sessionId, taskId, reason },
      traceId,
      timeoutMs: 30_000
    })
  },

  summary(): Promise<HealthSummary> {
    return request<HealthSummary>('/admin/health/summary')
  },

  conversations(limit = 20, before?: number): Promise<ConversationPage> {
    const query = new URLSearchParams({ limit: String(limit) })
    if (before != null) {
      query.set('before', String(before))
    }
    return request<ConversationPage>(`/conversations?${query.toString()}`)
  },

  conversation(sessionId: string): Promise<ConversationDetail> {
    return request<ConversationDetail>(`/conversations/${encodeURIComponent(sessionId)}`)
  },

  renameConversation(sessionId: string, title: string): Promise<ConversationSummary> {
    return request<ConversationSummary>(`/conversations/${encodeURIComponent(sessionId)}`, {
      method: 'PATCH',
      body: { title }
    })
  },

  deleteConversation(sessionId: string): Promise<{ deleted: boolean }> {
    return request<{ deleted: boolean }>(`/conversations/${encodeURIComponent(sessionId)}`, {
      method: 'DELETE'
    })
  },

  tools(): Promise<ToolInfo[]> {
    return request<ToolInfo[]>('/admin/tools')
  }
}
