import { httpGet, httpPost, httpPut } from './http'
import type { PageResult } from './rdmp'

const BASE = '/api/rdmp/api/v1/users'

export interface UserView {
  id: number
  username: string
  displayName: string
  role: 'ADMIN' | 'USER'
  status: number
  mustChangePassword: boolean
  version: number
  lastLoginAt: string | null
  createdAt: string | null
}

export interface UserQuery {
  keyword?: string
  status?: number | null
  role?: string | null
  page?: number
  size?: number
}

export interface CreateUserBody {
  username: string
  displayName: string
  role: 'ADMIN' | 'USER'
  password: string
}

export interface UpdateUserBody {
  version: number
  displayName: string
  role: 'ADMIN' | 'USER'
  status: number
}

export function pageUsers(query: UserQuery = {}): Promise<PageResult<UserView>> {
  const params = new URLSearchParams()
  if (query.keyword) params.set('keyword', query.keyword)
  if (query.status !== null && query.status !== undefined) params.set('status', String(query.status))
  if (query.role) params.set('role', query.role)
  params.set('page', String(query.page ?? 1))
  params.set('size', String(query.size ?? 20))
  return httpGet<PageResult<UserView>>(`${BASE}?${params.toString()}`)
}

export function createUser(body: CreateUserBody): Promise<UserView> {
  return httpPost<UserView>(BASE, body)
}

export function updateUser(id: number, body: UpdateUserBody): Promise<UserView> {
  return httpPut<UserView>(`${BASE}/${id}`, body)
}

export function setUserStatus(id: number, version: number, status: number): Promise<UserView> {
  return httpPut<UserView>(`${BASE}/${id}/status`, { version, status })
}

export function resetUserPassword(id: number, password: string): Promise<void> {
  return httpPost<void>(`${BASE}/${id}/reset-password`, { password })
}
