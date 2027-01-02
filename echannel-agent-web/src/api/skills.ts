/**
 * 个人技能接口（任务 5.1，add-user-skills 4.1）：
 * 对话内安装与管理的 REST 客户端，走 http.ts 统一出口（网关 /api/agent 前缀）。
 * 身份语义与后端一致：X-User-Id 软约束（http.ts 自动注入当前登录名），
 * 上传为用户显式动作，不要求 allowedTools 授权（design.md D2 路径 A）。
 */
import { ApiError, http, newTraceId } from './http'
import { gatewayUrl } from '../gateway/config'
import { getCurrentUserId, getToken } from '../auth/session'

const BASE = (import.meta.env.VITE_API_BASE as string) ?? '/api/agent/api/v1'

/** 技能来源：PERSONAL 个人 / GLOBAL 全局 / EFFECTIVE 生效视图（同名个人覆盖全局） */
export type SkillSource = 'PERSONAL' | 'GLOBAL' | 'EFFECTIVE'

export interface SkillSummary {
  name: string
  description: string
  version?: string
  enabled: boolean
  updatedAt: number
  resourcePaths: string[]
  source: SkillSource
}

export interface SkillDetail extends Omit<SkillSummary, 'resourcePaths'> {
  content: string
  resourcePaths: string[]
}

export interface SkillUploadResult {
  name: string
  description: string
  overwritten: boolean
  source: SkillSource
}

export interface SkillForkResult {
  name: string
  message: string
}

interface UploadEnvelope<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

/**
 * multipart 技能包上传（.md 单文件或 .zip 目录包）。
 * 上传不走统一 JSON 包装出口（与 uploadAttachment 同模式）：
 * 首次同名冲突返回 409 + 现有版本摘要，调用方确认后带 overwrite=true 重放。
 */
export async function uploadSkillEnvelope(
  path: string,
  file: File,
  overwrite: boolean,
  options: { bearer?: boolean } = {}
): Promise<SkillUploadResult> {
  const traceId = newTraceId()
  const userId = getCurrentUserId()
  const token = options.bearer ? getTokenOrThrow() : null
  const form = new FormData()
  form.append('file', file, file.name)
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 60_000)
  let response: Response
  // 与 http.ts 统一出口：VITE_GATEWAY_URL 非空时走直连网关，同源部署时为相对路径
  const url = gatewayUrl(`${BASE}${path}`)
  try {
    response = await fetch(url, {
      method: 'POST',
      headers: {
        Accept: 'application/json',
        'X-Trace-Id': traceId,
        ...(userId ? { 'X-User-Id': userId } : {}),
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      },
      credentials: 'omit',
      cache: 'no-store',
      body: form,
      signal: controller.signal
    })
  } catch (err) {
    throw new ApiError(-1, err instanceof Error ? `技能上传失败：${err.message}` : '技能上传失败', traceId)
  } finally {
    clearTimeout(timer)
  }
  const raw = await response.text()
  let body: UploadEnvelope<SkillUploadResult>
  try {
    body = JSON.parse(raw) as UploadEnvelope<SkillUploadResult>
  } catch {
    throw new ApiError(-1, `技能上传响应不是合法 JSON（HTTP ${response.status}）`, traceId)
  }
  if (!response.ok || body.code !== 0) {
    throw new ApiError(body.code ?? -1, body.message || `技能上传失败（HTTP ${response.status}）`, body.traceId ?? traceId)
  }
  return body.data
}

function getTokenOrThrow(): string {
  return getToken() ?? ''
}

/** 上传个人技能包；409 由调用方捕获后弹覆盖确认。 */
export function uploadSkill(file: File, overwrite = false): Promise<SkillUploadResult> {
  return uploadSkillEnvelope('/skills/uploads', file, overwrite)
}

/** 生效视图列表：个人 + 全局，同名个人覆盖。 */
export function listSkills(): Promise<SkillSummary[]> {
  return http<SkillSummary[]>(`${BASE}/skills`, { userId: getCurrentUserId() })
}

/** 技能详情（含正文）；source 可选 personal/global/effective。 */
export function getSkill(name: string, source?: SkillSource): Promise<SkillDetail> {
  const query = source ? `?source=${encodeURIComponent(source)}` : ''
  return http<SkillDetail>(`${BASE}/skills/${encodeURIComponent(name)}${query}`, { userId: getCurrentUserId() })
}

/** fork 全局技能为个人副本（用户显式动作，REST 直达，不占用对话授权）。 */
export function forkSkill(name: string): Promise<SkillForkResult> {
  return http<SkillForkResult>(`${BASE}/skills/${encodeURIComponent(name)}/fork`, {
    method: 'POST',
    userId: getCurrentUserId()
  })
}

/** 启停个人技能。 */
export function setSkillEnabled(name: string, enabled: boolean): Promise<void> {
  return http<void>(`${BASE}/skills/${encodeURIComponent(name)}/enabled`, {
    method: 'POST',
    body: { enabled },
    userId: getCurrentUserId()
  })
}

/** 删除个人技能（移入回收站）；confirm=true 为强制确认口径。 */
export function deleteSkill(name: string): Promise<void> {
  return http<void>(`${BASE}/skills/${encodeURIComponent(name)}?confirm=true`, {
    method: 'DELETE',
    userId: getCurrentUserId()
  })
}
