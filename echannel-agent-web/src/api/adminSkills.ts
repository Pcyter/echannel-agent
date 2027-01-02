/**
 * 全局技能管理员接口（任务 5.1/4b.4，add-user-skills）：
 * 仅 ADMIN 角色可用（后端 Bearer + 角色门禁，前端入口由 adminOnly 导航过滤）。
 * 所有请求带 Bearer（http.ts 对 /api/agent/** 统一注入；上传单独补 Authorization 头）。
 */
import { ApiError, http } from './http'
import { getToken } from '../auth/session'
import { uploadSkillEnvelope, type SkillDetail, type SkillSummary, type SkillUploadResult } from './skills'

const BASE = (import.meta.env.VITE_API_BASE as string) ?? '/api/agent/api/v1'

/** 未登录或会话失效时提示先登录（http.ts 的 401/1013 通道会同时清理会话）。 */
function requireToken(): string {
  const token = getToken()
  if (!token) {
    throw new ApiError(-1, '请先登录后再维护全局技能')
  }
  return token
}

/** 上传全局技能包；409 同名冲突由调用方确认后带 overwrite=true 重放。 */
export function uploadGlobalSkill(file: File, overwrite = false): Promise<SkillUploadResult> {
  requireToken()
  return uploadSkillEnvelope('/admin/skills/uploads', file, overwrite, { bearer: true })
}

/** 全局技能列表。 */
export function listGlobalSkills(): Promise<SkillSummary[]> {
  return http<SkillSummary[]>(`${BASE}/admin/skills`)
}

/** 全局技能详情（含正文，无绝对路径）。 */
export function getGlobalSkill(name: string): Promise<SkillDetail> {
  return http<SkillDetail>(`${BASE}/admin/skills/${encodeURIComponent(name)}`)
}

/** 停用后全用户不再匹配该全局技能；已 fork 的个人副本不受影响。 */
export function setGlobalSkillEnabled(name: string, enabled: boolean): Promise<void> {
  return http<void>(`${BASE}/admin/skills/${encodeURIComponent(name)}/enabled`, {
    method: 'POST',
    body: { enabled }
  })
}

/** 删除全局技能（移入回收站）；confirm=true 为强制确认口径。 */
export function deleteGlobalSkill(name: string): Promise<void> {
  return http<void>(`${BASE}/admin/skills/${encodeURIComponent(name)}?confirm=true`, {
    method: 'DELETE'
  })
}
