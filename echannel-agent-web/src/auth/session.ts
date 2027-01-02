/**
 * RDMP 认证会话（sessionStorage）：Token 与用户摘要绑定管理，
 * 关闭标签即失效；401/1013 时统一由 http.ts 触发 notifyUnauthorized 清理。
 */

export interface AuthUser {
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

const TOKEN_KEY = 'rdmp.auth.token'
const USER_KEY = 'rdmp.auth.user'

type UnauthorizedHandler = () => void
const handlers = new Set<UnauthorizedHandler>()

export function getToken(): string | null {
  try {
    return sessionStorage.getItem(TOKEN_KEY) || null
  } catch {
    return null
  }
}

export function getUser(): AuthUser | null {
  try {
    const raw = sessionStorage.getItem(USER_KEY)
    if (!raw) return null
    return JSON.parse(raw) as AuthUser
  } catch {
    return null
  }
}

/** 当前登录用户名：用于对话请求的操作人标识；未登录返回 undefined，由后端按匿名处理。 */
export function getCurrentUserId(): string | undefined {
  const username = getUser()?.username?.trim()
  return username ? username : undefined
}

export function setSession(token: string, user: AuthUser): void {
  try {
    sessionStorage.setItem(TOKEN_KEY, token)
    sessionStorage.setItem(USER_KEY, JSON.stringify(user))
  } catch {
    // 隐私模式下存储不可用，当前页仍可凭内存态运行
  }
}

export function setUser(user: AuthUser): void {
  try {
    sessionStorage.setItem(USER_KEY, JSON.stringify(user))
  } catch {
    // 同上
  }
}

export function clearSession(): void {
  try {
    sessionStorage.removeItem(TOKEN_KEY)
    sessionStorage.removeItem(USER_KEY)
  } catch {
    // 同上
  }
  localStorage.removeItem('rdmp.userId')
}

export function onUnauthorized(handler: UnauthorizedHandler): () => void {
  handlers.add(handler)
  return () => handlers.delete(handler)
}

export function notifyUnauthorized(): void {
  clearSession()
  for (const handler of handlers) {
    handler()
  }
}
