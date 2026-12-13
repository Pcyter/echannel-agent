import { httpDelete, httpGet, httpPost, httpPut, type HttpOptions } from './http'

/**
 * RDMP 业务接口封装（FE-04~09）。
 * 全部经网关 '/api/rdmp' 前缀（fe0103 http 层解包，业务直接拿 data）。
 * 写操作必须带 version（乐观锁 1005）；X-User-Id 由调用方透传当前用户。
 */

const BASE = '/api/rdmp/api/v1'

// ---------- 通用 ----------

export interface PageResult<T> {
  total: number
  page: number
  size: number
  records: T[]
}

// ---------- 项目（U01-U04） ----------

export interface ProjectView {
  id: number
  projectCode: string
  name: string
  description: string | null
  owner: string | null
  status: number
  createdAt: string
  updatedAt: string
}

export interface ProjectDetail extends ProjectView {
  statusCounts: Record<string, number>
}

export interface CreateProjectRequest {
  projectCode: string
  name: string
  description?: string
  owner?: string
}

export function listProjects(options?: HttpOptions): Promise<ProjectView[]> {
  return httpGet<ProjectView[]>(`${BASE}/projects`, options)
}

export function getProject(id: number, options?: HttpOptions): Promise<ProjectDetail> {
  return httpGet<ProjectDetail>(`${BASE}/projects/${id}`, options)
}

export function createProject(body: CreateProjectRequest, options?: HttpOptions): Promise<ProjectView> {
  return httpPost<ProjectView>(`${BASE}/projects`, body, options)
}

export function archiveProject(id: number, options?: HttpOptions): Promise<ProjectView> {
  return httpPost<ProjectView>(`${BASE}/projects/${id}/archive`, undefined, options)
}

// ---------- 需求（U05-U08） ----------

export interface RequirementView {
  id: number
  reqCode: string
  projectId: number
  title: string
  description: string | null
  type: string | null
  priority: string | null
  status: string
  owner: string | null
  reporter: string | null
  reviewer: string | null
  expectDate: string | null
  acceptDate: string | null
  version: number
  createdBy: string | null
  updatedBy: string | null
  createdAt: string
  updatedAt: string
}

export interface LabelColor {
  code: string
  label: string
  color: string | null
}

export interface RequirementDetail {
  requirement: RequirementView
  type: LabelColor | null
  priority: LabelColor | null
  status: LabelColor | null
}

export interface RequirementQuery {
  projectId?: number | null
  status?: string | null
  priority?: string | null
  type?: string | null
  keyword?: string
  page?: number
  size?: number
}

export interface CreateRequirementRequest {
  projectId: number
  title: string
  description?: string
  type?: string
  priority?: string
  owner?: string
  reviewer?: string
  expectDate?: string
}

export interface UpdateRequirementRequest {
  version: number
  title?: string
  description?: string
  type?: string
  priority?: string
  owner?: string
  reviewer?: string
  expectDate?: string
}

export function pageRequirements(query: RequirementQuery, options?: HttpOptions): Promise<PageResult<RequirementView>> {
  const params = new URLSearchParams()
  if (query.projectId != null) params.set('projectId', String(query.projectId))
  if (query.status) params.set('status', query.status)
  if (query.priority) params.set('priority', query.priority)
  if (query.type) params.set('type', query.type)
  if (query.keyword) params.set('keyword', query.keyword)
  params.set('page', String(query.page ?? 1))
  params.set('size', String(query.size ?? 20))
  return httpGet<PageResult<RequirementView>>(`${BASE}/requirements?${params.toString()}`, options)
}

export function getRequirement(id: number, options?: HttpOptions): Promise<RequirementDetail> {
  return httpGet<RequirementDetail>(`${BASE}/requirements/${id}`, options)
}

export function createRequirement(
  body: CreateRequirementRequest,
  options?: HttpOptions
): Promise<RequirementView> {
  return httpPost<RequirementView>(`${BASE}/requirements`, body, options)
}

export function updateRequirement(
  id: number,
  body: UpdateRequirementRequest,
  options?: HttpOptions
): Promise<RequirementView> {
  return httpPut<RequirementView>(`${BASE}/requirements/${id}`, body, options)
}

// ---------- 流转（U09） ----------

export interface TransitionRequest {
  action: string
  remark?: string
  version: number
}

export function transitionRequirement(
  id: number,
  body: TransitionRequest,
  options?: HttpOptions
): Promise<RequirementView> {
  return httpPost<RequirementView>(`${BASE}/requirements/${id}/transitions`, body, options)
}

// ---------- 评论（U10） ----------

export interface CommentView {
  id: number
  requirementId: number
  content: string
  author: string | null
  createdAt: string
}

export function listComments(id: number, options?: HttpOptions): Promise<CommentView[]> {
  return httpGet<CommentView[]>(`${BASE}/requirements/${id}/comments`, options)
}

export function createComment(id: number, content: string, options?: HttpOptions): Promise<CommentView> {
  return httpPost<CommentView>(`${BASE}/requirements/${id}/comments`, { content }, options)
}

// ---------- 历史（U11） ----------

export interface HistoryView {
  id: number
  action: string
  field: string | null
  oldValue: string | null
  newValue: string | null
  remark: string | null
  operator: string | null
  createdAt: string
}

export function listHistory(id: number, options?: HttpOptions): Promise<HistoryView[]> {
  return httpGet<HistoryView[]>(`${BASE}/requirements/${id}/history`, options)
}

// ---------- 统计（U12） ----------

export function requirementStats(projectId?: number | null, options?: HttpOptions): Promise<Record<string, number>> {
  const qs = projectId != null ? `?projectId=${projectId}` : ''
  return httpGet<Record<string, number>>(`${BASE}/requirements/stats${qs}`, options)
}

// ---------- 字典（O01-O05） ----------

export interface DictTypeView {
  id: number
  dictType: string
  name: string | null
  remark: string | null
}

export interface DictItemView {
  id: number
  dictType: string
  itemCode: string
  itemLabel: string
  sort: number | null
  color: string | null
  status: number | null
  version: number
  remark: string | null
  createdBy: string | null
  updatedBy: string | null
  createdAt: string
  updatedAt: string
}

export function listDictTypes(options?: HttpOptions): Promise<DictTypeView[]> {
  return httpGet<DictTypeView[]>(`${BASE}/dicts/types`, options)
}

export function listDictItems(type: string, options?: HttpOptions): Promise<DictItemView[]> {
  return httpGet<DictItemView[]>(`${BASE}/dicts/${encodeURIComponent(type)}/items`, options)
}

export function createDictItem(
  body: { dictType: string; itemCode: string; itemLabel: string; sort?: number; color?: string; remark?: string },
  options?: HttpOptions
): Promise<DictItemView> {
  return httpPost<DictItemView>(`${BASE}/dicts/items`, body, options)
}

export function updateDictItem(
  id: number,
  body: { version: number; itemLabel?: string; sort?: number; color?: string; status?: number; remark?: string },
  options?: HttpOptions
): Promise<DictItemView> {
  return httpPut<DictItemView>(`${BASE}/dicts/items/${id}`, body, options)
}

export function deleteDictItem(id: number, options?: HttpOptions): Promise<void> {
  return httpDelete<void>(`${BASE}/dicts/items/${id}`, options)
}
