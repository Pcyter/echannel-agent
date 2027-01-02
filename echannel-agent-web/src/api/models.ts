/**
 * 模型接入管理接口（/api/v1/admin/models）：
 * 仅 ADMIN 角色可用（后端 Bearer + 角色门禁，前端入口由 adminOnly 导航过滤）。
 * 统一走 http.ts 出口；列表与详情只返回掩码状态，凭证仅写不回显。
 */
import { http } from './http'

const BASE = (import.meta.env.VITE_API_BASE as string) ?? '/api/agent/api/v1'

export type ModelProtocol = 'OPENAI_COMPATIBLE' | 'ANTHROPIC_MESSAGES' | 'OLLAMA'
export type ModelRole = 'VISION' | 'REASONING' | 'LIGHTWEIGHT' | 'FALLBACK'

export interface ModelEntryView {
  id: string
  name: string
  protocol: ModelProtocol
  baseUrl: string
  model: string
  authStyle: string
  strictOutput: boolean
  supportsMultimodal: boolean
  connectTimeoutMs: number
  readTimeoutMs: number
  roles: ModelRole[]
  enabled: boolean
  credentialStatus: string
  credentialEnvRef: string
}

export interface ModelRoutingView {
  vision: string
  reasoning: string
  lightweight: string
  fallback: string
  applied: boolean
}

export interface ModelConfigView {
  entries: ModelEntryView[]
  routing: ModelRoutingView
}

export interface ModelEntryForm {
  id: string
  name: string
  protocol: ModelProtocol
  baseUrl: string
  model: string
  credential?: string
  clearCredential?: boolean
  authStyle: string
  strictOutput: boolean
  supportsMultimodal: boolean
  connectTimeoutMs: number
  readTimeoutMs: number
  roles: ModelRole[]
  enabled: boolean
}

export interface ModelProbeView {
  reachable: boolean
  elapsedMs: number
  message: string
}

export function getModelConfig(): Promise<ModelConfigView> {
  return http<ModelConfigView>(`${BASE}/admin/models`)
}

export function saveModelEntry(entry: ModelEntryForm): Promise<ModelConfigView> {
  return http<ModelConfigView>(`${BASE}/admin/models`, {
    method: 'POST',
    body: entry
  })
}

export function setModelEnabled(id: string, enabled: boolean): Promise<ModelConfigView> {
  return http<ModelConfigView>(`${BASE}/admin/models/${encodeURIComponent(id)}/enabled`, {
    method: 'POST',
    body: { enabled }
  })
}

export function deleteModelEntry(id: string): Promise<ModelConfigView> {
  return http<ModelConfigView>(`${BASE}/admin/models/${encodeURIComponent(id)}`, {
    method: 'DELETE'
  })
}

export function saveModelRouting(routing: {
  vision: string
  reasoning: string
  lightweight: string
  fallback: string
}): Promise<ModelConfigView> {
  return http<ModelConfigView>(`${BASE}/admin/models/routing`, {
    method: 'PUT',
    body: routing
  })
}

export function probeModelEntry(id: string): Promise<ModelProbeView> {
  return http<ModelProbeView>(`${BASE}/admin/models/${encodeURIComponent(id)}/probe`, {
    method: 'POST',
    timeoutMs: 90_000
  })
}
