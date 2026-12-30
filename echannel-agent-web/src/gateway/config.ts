/**
 * 网关统一出口配置（V1.4）。
 *
 * 统一出口配置（V1.4 起为网关，monolith v1.0 起为单体入口）。
 *
 * 路由表、前缀匹配、Trace 透传全部收敛到后端 `echannel-agent-app`(:8080)
 * 单体入口过滤链（独立网关形态仍由 `echannel-agent-gateway` 提供）。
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
