import { gatewayUrl } from '../gateway/config'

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
  /** 单请求超时（毫秒）；缺省 60_000 */
  timeoutMs?: number
}

interface WrappedResponse<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

const DEFAULT_TIMEOUT_MS = 60_000

function newTraceId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID()
  }
  return `web-${Date.now()}-${Math.random().toString(16).slice(2)}`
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
  const userId = options.userId ?? 'anonymous'
  const timeoutMs = options.timeoutMs ?? DEFAULT_TIMEOUT_MS

  const headers: Record<string, string> = {
    Accept: 'application/json',
    'X-Trace-Id': traceId,
    'X-User-Id': userId,
    ...(options.headers ?? {})
  }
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
    throw new ApiError(body.code ?? -1, body.message || `请求失败（HTTP ${response.status}）`, body.traceId ?? traceId)
  }
  return body.data
}

export const httpGet = <T>(path: string, options?: HttpOptions) => http<T>(path, { ...options, method: 'GET' })
export const httpPost = <T>(path: string, body?: unknown, options?: HttpOptions) =>
  http<T>(path, { ...options, method: 'POST', body })
export const httpPut = <T>(path: string, body?: unknown, options?: HttpOptions) =>
  http<T>(path, { ...options, method: 'PUT', body })
export const httpDelete = <T>(path: string, options?: HttpOptions) => http<T>(path, { ...options, method: 'DELETE' })
