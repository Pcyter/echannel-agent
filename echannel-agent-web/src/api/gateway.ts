import { GATEWAY_HEALTH_PATH, GATEWAY_ROUTES_PATH, gatewayUrl } from '../gateway/config'

/**
 * 网关自有只读接口封装（V1.4）。
 *
 * 网关的 `/api/v1/gateway/**` 响应体不是业务侧的 `{code,message,data}` 结构
 * （routes / targets 直接挂在顶层），故此处用裸 fetch 解析，不走 http.ts 的解包逻辑。
 */

export interface GatewayRouteView {
  id: string
  name: string
  prefix: string
  target: string
  builtin: boolean
  enabled: boolean
  status: string
}

export interface GatewayTargetHealth {
  id: string
  name: string
  prefix: string
  /** UP / DOWN / UNKNOWN */
  status: string
  /** 服务端探测时间（ISO 字符串） */
  checkedAt: string
  detail: string
}

async function getJson<T>(path: string): Promise<T> {
  const url = gatewayUrl(path)
  let resp: Response
  try {
    resp = await fetch(url, { credentials: 'omit', cache: 'no-store' })
  } catch (err) {
    throw new Error(`网关不可达（${url}）：${err instanceof Error ? err.message : String(err)}`)
  }
  if (!resp.ok) {
    throw new Error(`网关接口失败 HTTP ${resp.status}（${path}）`)
  }
  const raw = await resp.text()
  try {
    return JSON.parse(raw) as T
  } catch {
    throw new Error(`网关接口响应不是合法 JSON（${path}）`)
  }
}

/** 网关路由表（服务端 yml 为唯一来源，前端只读） */
export async function listGatewayRoutes(): Promise<GatewayRouteView[]> {
  const body = await getJson<{
    code: number
    message: string
    routes?: GatewayRouteView[]
  }>(GATEWAY_ROUTES_PATH)
  if (body.code !== 0) {
    throw new Error(body.message || '网关路由表读取失败')
  }
  return body.routes ?? []
}

/** 网关聚合健康（探活由服务端发起，前端不再直连上游） */
export async function fetchGatewayHealth(): Promise<GatewayTargetHealth[]> {
  const body = await getJson<{
    code: number
    message: string
    targets?: GatewayTargetHealth[]
  }>(GATEWAY_HEALTH_PATH)
  if (body.code !== 0) {
    throw new Error(body.message || '网关健康状态读取失败')
  }
  return body.targets ?? []
}
