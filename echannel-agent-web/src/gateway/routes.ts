import { reactive, readonly } from 'vue'

export interface GatewayRoute {
  id: string
  prefix: string
  target: string
  builtin: boolean
}

const STORAGE_KEY = 'rdmp.gateway.routes'

/** 预置路由：builtin=true，不可删除，仅地址可改 */
function builtinRoutes(): GatewayRoute[] {
  return [
    { id: 'builtin-agent', prefix: '/api/agent', target: 'http://localhost:8081', builtin: true },
    { id: 'builtin-rdmp', prefix: '/api/rdmp', target: 'http://localhost:8084', builtin: true }
  ]
}

function isBlank(v: unknown): boolean {
  return typeof v !== 'string' || v.trim() === ''
}

function normalizeTarget(target: string): string {
  return target.trim().replace(/\/+$/, '')
}

function isValidPrefix(prefix: string): boolean {
  return /^\/[\w\-./]*$/.test(prefix)
}

function isValidTarget(target: string): boolean {
  return /^https?:\/\/[\w.\-]+(:\d+)?(\/[\w\-./]*)?$/.test(target)
}

/** 从 localStorage 读取路由表；损坏/缺失时回退预置并回写 */
function load(): GatewayRoute[] {
  let stored: unknown = null
  try {
    stored = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? 'null')
  } catch {
    stored = null
  }
  if (!Array.isArray(stored)) {
    return builtinRoutes()
  }
  const custom: GatewayRoute[] = []
  for (const item of stored) {
    if (
      item &&
      typeof item === 'object' &&
      !isBlank((item as GatewayRoute).id) &&
      !isBlank((item as GatewayRoute).prefix) &&
      !isBlank((item as GatewayRoute).target) &&
      (item as GatewayRoute).builtin !== true
    ) {
      custom.push({
        id: (item as GatewayRoute).id,
        prefix: (item as GatewayRoute).prefix,
        target: (item as GatewayRoute).target,
        builtin: false
      })
    }
  }
  // 预置路由以代码内定义为准（地址取本地已改的），保证预置永不缺失
  const savedBuiltin = new Map<string, string>()
  for (const item of stored) {
    if (item && typeof item === 'object' && (item as GatewayRoute).builtin === true) {
      const r = item as GatewayRoute
      if (!isBlank(r.id) && !isBlank(r.target)) savedBuiltin.set(r.id, normalizeTarget(r.target))
    }
  }
  return [
    ...builtinRoutes().map(r => ({ ...r, target: savedBuiltin.get(r.id) ?? r.target })),
    ...custom
  ]
}

const state = reactive<{ routes: GatewayRoute[] }>({ routes: load() })

function persist(): void {
  localStorage.setItem(STORAGE_KEY, JSON.stringify(state.routes))
}

function newId(): string {
  return `route-${Date.now()}-${Math.random().toString(16).slice(2, 8)}`
}

/** G01：最长前缀匹配。命中返回路由，未命中返回 null */
export function resolve(prefixPath: string): GatewayRoute | null {
  let best: GatewayRoute | null = null
  for (const r of state.routes) {
    if (prefixPath === r.prefix || prefixPath.startsWith(r.prefix.endsWith('/') ? r.prefix : r.prefix + '/')) {
      if (!best || r.prefix.length > best.prefix.length) best = r
    }
  }
  return best
}

export interface RouteError {
  field: 'prefix' | 'target'
  message: string
}

export function addRoute(prefix: string, target: string): RouteError | null {
  const p = prefix.trim()
  const t = normalizeTarget(target)
  if (!isValidPrefix(p)) return { field: 'prefix', message: '前缀必须以 / 开头，仅含字母数字与 -._/' }
  if (!isValidTarget(t)) return { field: 'target', message: '目标必须是 http(s)://host:port 形式的绝对地址' }
  if (state.routes.some(r => r.prefix === p)) return { field: 'prefix', message: '该前缀已存在' }
  state.routes.push({ id: newId(), prefix: p, target: t, builtin: false })
  persist()
  return null
}

export function updateTarget(id: string, target: string): RouteError | null {
  const t = normalizeTarget(target)
  if (!isValidTarget(t)) return { field: 'target', message: '目标必须是 http(s)://host:port 形式的绝对地址' }
  const route = state.routes.find(r => r.id === id)
  if (!route) return { field: 'target', message: '路由不存在' }
  route.target = t
  persist()
  return null
}

/** 预置路由不可删除（S3） */
export function removeRoute(id: string): RouteError | null {
  const route = state.routes.find(r => r.id === id)
  if (!route) return { field: 'prefix', message: '路由不存在' }
  if (route.builtin) return { field: 'prefix', message: '预置路由不可删除，仅地址可修改' }
  state.routes = state.routes.filter(r => r.id !== id)
  persist()
  return null
}

export function useRoutes() {
  return readonly(state)
}
