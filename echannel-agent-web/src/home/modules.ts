/**
 * 控制台视图标识与侧栏导航注册表（design.md D1/D2）。
 * 跨模块入口统一由此表渲染，顶栏不再维护视图切换链接。
 */

export type ViewName =
  | 'home'
  | 'requirements'
  | 'dicts'
  | 'graph'
  | 'status'
  | 'models'
  | 'users'
  | 'skills'
  | 'ai'

export interface NavItem {
  id: ViewName
  label: string
  icon: 'home' | 'requirements' | 'dicts' | 'graph' | 'status' | 'models' | 'users' | 'skills' | 'ai'
  adminOnly?: boolean
}

export const VIEW_NAMES: ViewName[] = [
  'home',
  'requirements',
  'dicts',
  'graph',
  'status',
  'models',
  'users',
  'skills',
  'ai',
]

export const NAV_ITEMS: NavItem[] = [
  { id: 'home', label: '工作台', icon: 'home' },
  { id: 'requirements', label: '需求管理', icon: 'requirements' },
  { id: 'dicts', label: '字典维护', icon: 'dicts' },
  { id: 'graph', label: '流程视图', icon: 'graph' },
  { id: 'status', label: '运维台', icon: 'status' },
  { id: 'models', label: '模型管理', icon: 'models', adminOnly: true },
  { id: 'users', label: '用户管理', icon: 'users', adminOnly: true },
  { id: 'skills', label: '全局技能', icon: 'skills', adminOnly: true },
  { id: 'ai', label: 'AI 助手', icon: 'ai' },
]

export const VIEW_TITLES: Record<ViewName, string> = {
  home: '工作台',
  requirements: '需求管理',
  dicts: '字典维护',
  graph: '流程视图',
  status: '运维台',
  models: '模型管理',
  users: '用户管理',
  skills: '全局技能',
  ai: 'AI 助手',
}

export function resolveView(view: string | null): ViewName {
  return VIEW_NAMES.includes(view as ViewName) ? (view as ViewName) : 'home'
}
