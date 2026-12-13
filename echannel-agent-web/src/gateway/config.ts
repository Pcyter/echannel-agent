/**
 * 网关统一出口配置（V1.4）。
 *
 * 网关能力已全部收敛到后端 `echannel-agent-gateway`(:8080)：
 * 路由表、前缀匹配、探活、Trace 透传全部在服务端完成。
 * 前端不再持有 localStorage 路由表、不做最长前缀匹配、不直连上游、
 * 也没有 backend/local 双轨开关——这里只剩"一个出口地址"。
 */

/**
 * 网关出口。留空 = 同源相对路径（开发由 vite proxy 转发，生产由 nginx 反代 /api）。
 * 需要跨域直连网关时（如前后端分域部署）填绝对地址，如 http://localhost:8080。
 */
export const GATEWAY_URL: string = (import.meta.env.VITE_GATEWAY_URL as string)?.replace(/\/+$/, '') ?? ''

/** 拼接网关路径 */
export function gatewayUrl(path: string): string {
  return `${GATEWAY_URL}${path}`
}

/** 业务前缀（与后端网关 yml 路由一一对应，前端不得擅自改动） */
export const PREFIX_RDMP = '/api/rdmp'
export const PREFIX_AGENT = '/api/agent'

/** 网关自有只读接口 */
export const GATEWAY_ROUTES_PATH = '/api/v1/gateway/routes'
export const GATEWAY_HEALTH_PATH = '/api/v1/gateway/health'
