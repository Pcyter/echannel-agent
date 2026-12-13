import { reactive } from 'vue'
import { useRoutes } from './routes'

export type HealthState = 'unknown' | 'checking' | 'up' | 'down'

export interface TargetHealth {
  state: HealthState
  /** 最近一次探测时间（ms 时间戳） */
  checkedAt: number | null
  detail: string
}

const PROBE_INTERVAL_MS = 30_000

const state = reactive<Record<string, TargetHealth>>({})

function record(target: string, health: TargetHealth): void {
  state[target] = health
}

/** G03：探活单个目标（探活失败不重试，30s 自然周期） */
export async function probe(target: string): Promise<void> {
  record(target, { state: 'checking', checkedAt: Date.now(), detail: '' })
  try {
    const resp = await fetch(`${target}/actuator/health`, {
      method: 'GET',
      // 探活无需 cookie；带 cache-busting 避免中间层缓存
      credentials: 'omit',
      cache: 'no-store'
    })
    if (!resp.ok) {
      record(target, { state: 'down', checkedAt: Date.now(), detail: `HTTP ${resp.status}` })
      return
    }
    const body = (await resp.json().catch(() => null)) as { status?: string } | null
    const status = body?.status
    if (status === 'UP') {
      record(target, { state: 'up', checkedAt: Date.now(), detail: 'UP' })
    } else {
      record(target, { state: 'down', checkedAt: Date.now(), detail: status ? `status=${status}` : '响应无 status 字段' })
    }
  } catch {
    record(target, { state: 'down', checkedAt: Date.now(), detail: '连接失败' })
  }
}

async function probeAll(): Promise<void> {
  const targets = Array.from(new Set(useRoutes().routes.map(r => r.target)))
  await Promise.all(targets.map(t => probe(t)))
}

let timer: ReturnType<typeof setInterval> | null = null

/** 启动 30s 轮询；重复调用不叠加定时器 */
export function startProbing(): void {
  if (timer !== null) return
  void probeAll()
  timer = setInterval(() => void probeAll(), PROBE_INTERVAL_MS)
}

export function stopProbing(): void {
  if (timer !== null) {
    clearInterval(timer)
    timer = null
  }
}

export function useHealth(): Record<string, TargetHealth> {
  return state
}
