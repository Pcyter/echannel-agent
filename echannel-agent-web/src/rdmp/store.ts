import { reactive } from 'vue'
import { listDictItems, type DictItemView } from '../api/rdmp'
import { getUser } from '../auth/session'

/**
 * RDMP 简单 reactive store（不引 pinia，ADR-20261213-12）：
 * - 当前用户派生自认证会话（sessionStorage 中的登录用户名，缺省 anonymous）
 * - 字典缓存（按类型，页面加载时拉取；字典缺失回退 code，BR-14）
 */

export const DICT_TYPE = 'REQ_TYPE'
export const DICT_PRIORITY = 'REQ_PRIORITY'
export const DICT_STATUS = 'REQ_STATUS_LABEL'

/** 8 状态固定序（与后端枚举/统计键一致） */
export const STATUS_CODES = [
  'DRAFT',
  'REVIEWING',
  'SCHEDULED',
  'DEVELOPING',
  'ACCEPTED',
  'REJECTED',
  'CLOSED',
  'CANCELLED'
] as const

/** 状态机（C01）：状态 → 可用动作 */
export const TRANSITIONS: Record<string, string[]> = {
  DRAFT: ['submit_review', 'cancel'],
  REVIEWING: ['approve', 'reject', 'cancel'],
  SCHEDULED: ['start_dev', 'cancel'],
  DEVELOPING: ['accept', 'cancel'],
  ACCEPTED: ['close', 'cancel'],
  REJECTED: ['rework', 'cancel'],
  CLOSED: [],
  CANCELLED: []
}

/** 动作中文文案 */
export const ACTION_LABELS: Record<string, string> = {
  submit_review: '提交评审',
  approve: '通过',
  reject: '驳回',
  cancel: '取消需求',
  start_dev: '启动开发',
  accept: '验收通过',
  close: '关闭',
  rework: '返工'
}

interface RdmpState {
  /** 字典缓存：type → items */
  dicts: Record<string, DictItemView[]>
  /** 加载失败记录（避免页面崩溃，UI 提示后端离线即可） */
  dictErrors: Record<string, string>
}

const state = reactive<RdmpState>({
  dicts: {},
  dictErrors: {}
})

/** 当前操作人取自认证会话，禁止前端手工切换 */
export function currentUser(): string {
  return getUser()?.username ?? 'anonymous'
}

/** 兼容既有调用的空 options：身份由 http.ts 注入 Bearer Token，不再发 X-User-Id */
export function userOptions(): Record<string, never> {
  return {}
}

/** 拉取并缓存一个字典类型；失败记录错误但不抛出（页面保持可用） */
export async function loadDict(type: string): Promise<void> {
  try {
    state.dicts[type] = await listDictItems(type)
    delete state.dictErrors[type]
  } catch (err) {
    state.dictErrors[type] = err instanceof Error ? err.message : String(err)
  }
}

export function dictItems(type: string): DictItemView[] {
  return state.dicts[type] ?? []
}

/** code → label；字典缺失回退 code（BR-14） */
export function dictLabel(type: string, code: string | null | undefined): string {
  if (!code) return '-'
  const hit = (state.dicts[type] ?? []).find(i => i.itemCode === code)
  return hit ? hit.itemLabel : code
}

/** code → color（用于状态标签着色，缺失返回 undefined） */
export function dictColor(type: string, code: string | null | undefined): string | undefined {
  if (!code) return undefined
  const hit = (state.dicts[type] ?? []).find(i => i.itemCode === code)
  return hit?.color ?? undefined
}

/** 常用字典一次性拉取（状态/类型/优先级） */
export async function loadCoreDicts(): Promise<void> {
  await Promise.all([loadDict(DICT_STATUS), loadDict(DICT_TYPE), loadDict(DICT_PRIORITY)])
}

/** 错误码 → 用户提示（http 层已抛 ApiError{code,message}） */
export function errorText(code: number, fallback: string): string {
  const map: Record<number, string> = {
    1001: '数据不存在',
    1002: '当前状态不允许该操作',
    1005: '数据已被他人修改，已刷新为最新内容',
    1006: '参数不合法',
    1007: '终态需求不可修改',
    1008: '仅审批人可执行该操作',
    1009: '字典项被引用，不可删除',
    1010: '字典编码已存在',
    1011: '登录名或密码错误',
    1012: '账号已停用',
    1013: '请先登录',
    1014: '原密码错误',
    1015: '请先修改初始密码',
    1016: '无权限访问该资源',
    1017: '登录名已存在',
    1018: '系统必须保留至少一个启用管理员'
  }
  return map[code] ?? fallback
}
