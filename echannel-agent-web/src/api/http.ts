import { gatewayUrl } from '../gateway/config'
import { getToken, notifyUnauthorized } from '../auth/session'

export class ApiError extends Error {
  code: number
  traceId?: string

  constructor(code: number, message: string, traceId?: string) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.traceId = traceId
  }
}

export interface HttpOptions {
  method?: string
  body?: unknown
  headers?: Record<string, string>
  /** 显式指定调用方身份；缺省 anonymous */
  userId?: string
  /** 显式指定 traceId；缺省透传上下文（无则生成） */
  traceId?: string
  /** 显式指定任务标识；用于同一轮重试的幂等复用 */
  taskId?: string
  /** 单请求超时（毫秒）；缺省 60_000 */
  timeoutMs?: number
}

export interface StreamOptions extends HttpOptions {
  /** 每收到一个 SSE 帧回调一次（event 为帧名，data 为已解析的 JSON） */
  onEvent: (event: string, data: unknown) => void
}

/** 可取消的流式请求句柄；done 在流正常结束时 resolve，传输/超时失败时 reject ApiError。 */
export interface StreamHandle {
  abort(): void
  done: Promise<void>
}

interface WrappedResponse<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

const DEFAULT_TIMEOUT_MS = 60_000

export function newTraceId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID()
  }
  return `web-${Date.now()}-${Math.random().toString(16).slice(2)}`
}

function commonHeaders(options: HttpOptions, path: string): Record<string, string> {
  // Bearer 范围（任务 5.6）：RDMP 域与 Agent 域（含全局技能 /admin/skills/**）携带登录 token；
  // graph/runtime 域维持 X-User-Id 软约束口径，不带 Bearer
  const token = path.startsWith('/api/rdmp/') || path.startsWith('/api/agent/') ? getToken() : null
  return {
    Accept: 'application/json, text/event-stream',
    'X-Trace-Id': options.traceId ?? newTraceId(),
    ...(options.userId ? { 'X-User-Id': options.userId } : {}),
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
    ...(options.taskId ? { 'X-Task-Id': options.taskId } : {}),
    ...(options.headers ?? {})
  }
}

/** 会话失效统一清理；登录接口的 401（凭证错）不清理本地会话。 */
function handleUnauthorized(path: string, status: number, code?: number): void {
  if (path.includes('/auth/login')) return
  if (status === 401 || code === 1013) {
    notifyUnauthorized()
  }
}

/**
 * G05：统一请求入口（V1.4：固定走后端网关）。
 * - 所有 /api/** 请求交由后端网关按前缀剥离并转发，前端不再做前缀匹配
 * - 自动注入 X-Trace-Id（有则透传，无则 UUID）与 X-User-Id（缺省 anonymous）
 * - 响应 {code,message,data,traceId} 解包：code==0 返回 data，否则抛 ApiError
 * - AbortController 超时（默认 60s，可按请求覆盖）：超时抛 ApiError(-1)，
 *   与业务错误共用错误对象通道，调用方 catch 分支展示 message 即可
 */
export async function http<T>(path: string, options: HttpOptions = {}): Promise<T> {
  const url = gatewayUrl(path)

  const traceId = options.traceId ?? newTraceId()
  const timeoutMs = options.timeoutMs ?? DEFAULT_TIMEOUT_MS
  const headers = commonHeaders({ ...options, traceId }, path)
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }

  const controller = new AbortController()
  let timedOut = false
  const timer = setTimeout(() => {
    timedOut = true
    controller.abort()
  }, timeoutMs)

  let response: Response
  try {
    response = await fetch(url, {
      method: options.method ?? 'GET',
      headers,
      credentials: 'omit',
      cache: 'no-store',
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: controller.signal
    })
  } catch (err) {
    if (timedOut) {
      throw new ApiError(-1, `请求超时（${timeoutMs / 1000} 秒无响应），请稍后重试`, traceId)
    }
    throw new ApiError(
      -1,
      `网关请求失败（${path} → ${url}）：${
        err instanceof Error ? err.message : String(err)
      }`,
      traceId
    )
  } finally {
    clearTimeout(timer)
  }

  const raw = await response.text()
  let body: WrappedResponse<T>
  try {
    body = JSON.parse(raw) as WrappedResponse<T>
  } catch {
    throw new ApiError(-1, `响应不是合法 JSON（HTTP ${response.status}）`, traceId)
  }

  if (!response.ok || body.code !== 0) {
    handleUnauthorized(path, response.status, body.code)
    throw new ApiError(body.code ?? -1, body.message || `请求失败（HTTP ${response.status}）`, body.traceId ?? traceId)
  }
  return body.data
}

/**
 * SSE 流式请求：与 http() 共用网关出口、trace/user/task 头与超时语义。
 * 按空行分帧解析 event/data，忽略心跳注释帧；连接失败或超时统一抛 ApiError。
 */
export function httpStream(path: string, options: StreamOptions): StreamHandle {
  const url = gatewayUrl(path)
  const traceId = options.traceId ?? newTraceId()
  const timeoutMs = options.timeoutMs ?? DEFAULT_TIMEOUT_MS
  const headers = commonHeaders({ ...options, traceId }, path)
  headers['Content-Type'] = 'application/json'
  headers.Accept = 'text/event-stream'

  const controller = new AbortController()
  let timedOut = false
  const timer = setTimeout(() => {
    timedOut = true
    controller.abort()
  }, timeoutMs)

  const done = (async () => {
    let response: Response
    try {
      response = await fetch(url, {
        method: options.method ?? 'POST',
        headers,
        credentials: 'omit',
        cache: 'no-store',
        body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
        signal: controller.signal
      })
    } catch (err) {
      if (timedOut) {
        throw new ApiError(-1, `请求超时（${timeoutMs / 1000} 秒无响应），请稍后重试`, traceId)
      }
      throw new ApiError(-1, `网关连接失败（${path} → ${url}）：${err instanceof Error ? err.message : String(err)}`, traceId)
    } finally {
      clearTimeout(timer)
    }

    if (!response.ok || !response.body) {
      let message = `请求失败（HTTP ${response.status}）`
      let code = -1
      let responseTraceId = traceId
      try {
        const body = JSON.parse(await response.text()) as WrappedResponse<unknown>
        message = body.message || message
        code = body.code ?? code
        responseTraceId = body.traceId ?? traceId
      } catch {
        // 非 JSON 错误体：保留 HTTP 状态文案
      }
      handleUnauthorized(path, response.status, code)
      throw new ApiError(code, message, responseTraceId)
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder('utf-8')
    let buffer = ''
    try {
      while (true) {
        const { value, done: finished } = await reader.read()
        if (finished) {
          break
        }
        buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n')
        let split = buffer.indexOf('\n\n')
        while (split >= 0) {
          dispatchFrame(buffer.slice(0, split), options.onEvent)
          buffer = buffer.slice(split + 2)
          split = buffer.indexOf('\n\n')
        }
      }
      buffer += decoder.decode()
      if (buffer.trim()) {
        dispatchFrame(buffer, options.onEvent)
      }
    } catch (err) {
      if (timedOut) {
        throw new ApiError(-1, `请求超时（${timeoutMs / 1000} 秒无响应），请稍后重试`, traceId)
      }
      if (err instanceof ApiError) {
        throw err
      }
      throw new ApiError(-1, `连接中断：${err instanceof Error ? err.message : String(err)}`, traceId)
    }
  })()

  return {
    abort: () => {
      timedOut = false
      controller.abort()
    },
    done
  }
}

function dispatchFrame(block: string, onEvent: (event: string, data: unknown) => void): void {
  let event = 'message'
  const dataLines: string[] = []
  for (const line of block.split('\n')) {
    if (line.startsWith(':')) {
      continue
    }
    if (line.startsWith('event:')) {
      event = line.slice('event:'.length).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice('data:'.length).trim())
    }
  }
  if (dataLines.length === 0) {
    return
  }
  const raw = dataLines.join('\n')
  let parsed: unknown = raw
  try {
    parsed = JSON.parse(raw)
  } catch {
    // 非 JSON 帧按原字符串透传
  }
  onEvent(event, parsed)
}

/**
 * 原始响应请求：用于不经统一包装（{code,message,data}）的后端端点，如工作流视图。
 *
 * 复用同一网关出口、trace/user 头与超时语义；2xx 直接返回响应体，
 * 非 2xx 优先取响应体 message，取不到时回退 HTTP 状态文案。
 */
export async function httpRaw<T>(path: string, options: HttpOptions = {}): Promise<T> {
  const url = gatewayUrl(path)
  const traceId = options.traceId ?? newTraceId()
  const timeoutMs = options.timeoutMs ?? DEFAULT_TIMEOUT_MS
  const headers = commonHeaders({ ...options, traceId }, path)
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }

  const controller = new AbortController()
  let timedOut = false
  const timer = setTimeout(() => {
    timedOut = true
    controller.abort()
  }, timeoutMs)

  let response: Response
  try {
    response = await fetch(url, {
      method: options.method ?? 'GET',
      headers,
      credentials: 'omit',
      cache: 'no-store',
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: controller.signal
    })
  } catch (err) {
    if (timedOut) {
      throw new ApiError(-1, `请求超时（${timeoutMs / 1000} 秒无响应），请稍后重试`, traceId)
    }
    throw new ApiError(
      -1,
      `网关请求失败（${path} → ${url}）：${err instanceof Error ? err.message : String(err)}`,
      traceId
    )
  } finally {
    clearTimeout(timer)
  }

  const raw = await response.text()
  let body: unknown = raw
  try {
    body = raw ? JSON.parse(raw) : null
  } catch {
    // 非 JSON 响应体：保留原文
  }

  if (!response.ok) {
    const message =
      body != null && typeof body === 'object' && 'message' in body
        ? String((body as { message: unknown }).message)
        : `请求失败（HTTP ${response.status}）`
    handleUnauthorized(path, response.status)
    throw new ApiError(-1, message, traceId)
  }
  return body as T
}

export const httpGet = <T>(path: string, options?: HttpOptions) => http<T>(path, { ...options, method: 'GET' })

export const httpPost = <T>(path: string, body?: unknown, options?: HttpOptions) =>
  http<T>(path, { ...options, method: 'POST', body })
export const httpPut = <T>(path: string, body?: unknown, options?: HttpOptions) =>
  http<T>(path, { ...options, method: 'PUT', body })
export const httpDelete = <T>(path: string, options?: HttpOptions) => http<T>(path, { ...options, method: 'DELETE' })
