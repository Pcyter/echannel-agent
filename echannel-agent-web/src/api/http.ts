import { resolve } from '../gateway/routes'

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
}

interface WrappedResponse<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

function newTraceId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID()
  }
  return `web-${Date.now()}-${Math.random().toString(16).slice(2)}`
}

/**
 * G05：统一请求入口。
 * - 经网关路由表（最长前缀匹配）解析目标绝对地址直连
 * - 自动注入 X-Trace-Id（有则透传，无则 UUID）与 X-User-Id（缺省 anonymous）
 * - 响应 {code,message,data,traceId} 解包：code==0 返回 data，否则抛 ApiError
 */
export async function http<T>(path: string, options: HttpOptions = {}): Promise<T> {
  const route = resolve(path)
  if (!route) {
    throw new ApiError(-1, `网关无匹配路由：${path}（请在网关管理页配置前缀）`)
  }
  const url = `${route.target}${path}`

  const traceId = options.traceId ?? newTraceId()
  const userId = options.userId ?? 'anonymous'

  const headers: Record<string, string> = {
    Accept: 'application/json',
    'X-Trace-Id': traceId,
    'X-User-Id': userId,
    ...(options.headers ?? {})
  }
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }

  let response: Response
  try {
    response = await fetch(url, {
      method: options.method ?? 'GET',
      headers,
      credentials: 'omit',
      cache: 'no-store',
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined
    })
  } catch (err) {
    throw new ApiError(
      -1,
      `上游离线，请求可能失败（${route.prefix} → ${route.target}）：${
        err instanceof Error ? err.message : String(err)
      }`,
      traceId
    )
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
