import { http } from '../api/http'
import type { AuthUser } from './session'

const BASE = '/api/rdmp/api/v1/auth'

export interface LoginResponse {
  token: string
  tokenType: string
  expiresAt: string
  user: AuthUser
}

export function login(username: string, password: string): Promise<LoginResponse> {
  return http<LoginResponse>(`${BASE}/login`, { method: 'POST', body: { username, password } })
}

export function logout(): Promise<void> {
  return http<void>(`${BASE}/logout`, { method: 'POST' })
}

export function me(): Promise<AuthUser> {
  return http<AuthUser>(`${BASE}/me`)
}

export function changePassword(oldPassword: string, newPassword: string): Promise<void> {
  return http<void>(`${BASE}/change-password`, { method: 'POST', body: { oldPassword, newPassword } })
}
