import { ApiError, http, httpStream, newTraceId } from './http'
import { gatewayUrl } from '../gateway/config'
import { getCurrentUserId } from '../auth/session'
import type { StreamHandle } from './http'
import type {
  AttachmentRef,
  AttachmentUploadResult,
  ChatResponse,
  ChatStreamEvent,
  ConversationDetail,
  ConversationPage,
  ConversationSummary,
  HealthSummary,
  ToolInfo,
  UserProfileMemorySnapshot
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

interface UploadEnvelope<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

/**
 * 上传对话附件（multipart/form-data）：返回附件标识与访问地址。
 * 不走统一 JSON 包装出口，但沿用同一网关前缀、trace/user 头与错误解包语义。
 */
export async function uploadAttachment(file: File): Promise<AttachmentUploadResult> {
  const traceId = newTraceId()
  const userId = getCurrentUserId()
  const form = new FormData()
  form.append('file', file, file.name)
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 60_000)
  let response: Response
  try {
    response = await fetch(gatewayUrl(`${BASE}/chat/attachments`), {
      method: 'POST',
      headers: {
        Accept: 'application/json',
        'X-Trace-Id': traceId,
        ...(userId ? { 'X-User-Id': userId } : {})
      },
      credentials: 'omit',
      cache: 'no-store',
      body: form,
      signal: controller.signal
    })
  } catch (err) {
    throw new ApiError(-1, err instanceof Error ? `附件上传失败：${err.message}` : '附件上传失败', traceId)
  } finally {
    clearTimeout(timer)
  }
  const raw = await response.text()
  let body: UploadEnvelope<AttachmentUploadResult>
  try {
    body = JSON.parse(raw) as UploadEnvelope<AttachmentUploadResult>
  } catch {
    throw new ApiError(-1, `附件上传响应不是合法 JSON（HTTP ${response.status}）`, traceId)
  }
  if (!response.ok || body.code !== 0) {
    throw new ApiError(body.code ?? -1, body.message || `附件上传失败（HTTP ${response.status}）`, body.traceId ?? traceId)
  }
  return body.data
}

/** 取回附件二进制内容（按当前用户身份鉴权）：用于历史回填的图片缩略图预览。 */
export async function fetchAttachmentBlob(attachmentId: string): Promise<Blob> {
  const traceId = newTraceId()
  const userId = getCurrentUserId()
  const response = await fetch(gatewayUrl(`${BASE}/chat/attachments/${encodeURIComponent(attachmentId)}`), {
    headers: {
      Accept: '*/*',
      'X-Trace-Id': traceId,
      ...(userId ? { 'X-User-Id': userId } : {})
    },
    credentials: 'omit',
    cache: 'no-store'
  })
  if (!response.ok) {
    throw new ApiError(-1, '附件已过期或不可访问', traceId)
  }
  return response.blob()
}

export const api = {
  chat(sessionId: string, input: string, allowedTools: string[] = [],
       traceId?: string, taskId?: string, attachments: AttachmentRef[] = []): Promise<ChatResponse> {
    return request<ChatResponse>('/chat', {
      method: 'POST',
      body: { sessionId, input, allowedTools, attachments },
      traceId,
      taskId,
      timeoutMs: 180_000
    })
  },

  /** 流式对话：思考阶段与最终结果分帧回调，返回可取消句柄。 */
  chatStream(sessionId: string, input: string, allowedTools: string[],
             traceId: string, taskId: string,
             onEvent: (event: ChatStreamEvent) => void,
             attachments: AttachmentRef[] = []): StreamHandle {
    return httpStream(`${BASE}/chat/stream`, {
      method: 'POST',
      body: { sessionId, input, allowedTools, attachments },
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

  uploadAttachment,
  fetchAttachmentBlob,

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
  },

  /** 当前用户长期画像记忆快照；身份由 http.ts 的现有用户头注入。 */
  getProfileMemory(): Promise<UserProfileMemorySnapshot> {
    return request<UserProfileMemorySnapshot>('/profile/memory')
  },

  /** 删除指定字段；调用方必须提供非空 field。 */
  deleteProfileMemoryField(field: string): Promise<UserProfileMemorySnapshot> {
    return request<UserProfileMemorySnapshot>(
      `/profile/memory/${encodeURIComponent(field)}`,
      { method: 'DELETE' }
    )
  },

  /** 清空当前用户全部长期画像记忆；调用方负责二次确认。 */
  clearProfileMemory(): Promise<UserProfileMemorySnapshot> {
    return request<UserProfileMemorySnapshot>('/profile/memory?all=true', {
      method: 'DELETE'
    })
  }
}
