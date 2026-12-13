import { reactive, readonly } from 'vue'
import { listDictItems, type DictItemView } from '../api/rdmp'
import { fetchGatewayHealth } from '../api/gateway'

/**
 * RDMP 简单 reactive store（不引 pinia，ADR-20261213-12）：
 * - 当前用户（localStorage 'rdmp.userId'，缺省 anonymous；approve/reject 显隐与评论作者依赖）
 * - 字典缓存（按类型，页面加载时拉取；字典缺失回退 code，BR-14）
 */

const USER_KEY = 'rdmp.userId'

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

function loadUser(): string {
  const v = localStorage.getItem(USER_KEY)
  return v && v.trim() !== '' ? v.trim() : 'anonymous'
}

interface RdmpState {
  userId: string
  /** 字典缓存：type → items */
  dicts: Record<string, DictItemView[]>
  /** 加载失败记录（避免页面崩溃，UI 提示后端离线即可） */
  dictErrors: Record<string, string>
}

const state = reactive<RdmpState>({
  userId: loadUser(),
  dicts: {},
  dictErrors: {}
})

export function currentUser(): string {
  return state.userId
}

export function setUser(userId: string): void {
  const v = userId.trim()
  state.userId = v === '' ? 'anonymous' : v
  if (v === '') {
    localStorage.removeItem(USER_KEY)
  } else {
    localStorage.setItem(USER_KEY, state.userId)
  }
}

/** http 层 options：透传当前用户（评论作者 / 审批人校验依据） */
export function userOptions(): { userId: string } {
  return { userId: state.userId }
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

export async function reloadDict(type: string): Promise<void> {
  return loadDict(type)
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

/** 供 UI 探测后端可用性：读网关聚合健康中的 rdmp 目标状态（探活由网关服务端发起，前端不直连上游） */
export async function pingRdmp(): Promise<boolean> {
  try {
    const targets = await fetchGatewayHealth()
    const rdmp = targets.find(t => t.id === 'rdmp')
    return rdmp?.status === 'UP'
  } catch {
    return false
  }
}

/** 错误码 → 用户提示（http 层已抛 ApiError{code,message}） */
export function errorText(code: number, fallback: string): string {
  const map: Record<number, string> = {
    1001: '数据不存在',
    1002: '当前状态不允许该操作',
    1003: '项目已归档，禁止操作',
    1004: '项目编码已存在',
    1005: '数据已被他人修改，已刷新为最新内容',
    1006: '参数不合法',
    1007: '终态需求不可修改',
    1008: '仅审批人可执行该操作',
    1009: '字典项被引用，不可删除',
    1010: '字典编码已存在'
  }
  return map[code] ?? fallback
}

export function useRdmpStore() {
  return readonly(state)
}
