import { onUnauthorized } from './session'

let installed = false

/** 注册全局 401 回调：失效时应用回到登录页并保留当前深链。 */
export function installAuthGuard(onExpired: () => void): () => void {
  installed = true
  return onUnauthorized(onExpired)
}

export function isAuthGuardInstalled(): boolean {
  return installed
}

export function isRdmpPath(path: string): boolean {
  return path.startsWith('/api/rdmp/')
}
