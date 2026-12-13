import { reactive } from 'vue'
import { fetchGatewayHealth } from '../api/gateway'

export type HealthState = 'unknown' | 'up' | 'down'

export interface TargetHealth {
  state: HealthState
  /** 最近一次探测时间（ms 时间戳） */
  checkedAt: number | null
  detail: string
}

const PROBE_INTERVAL_MS = 30_000

/** key = 网关目标 id（rdmp / agent），值 = 网关服务端探测结果 */
const state = reactive<Record<string, TargetHealth>>({})

function record(id: string, health: TargetHealth): void {
  state[id] = health
}

/**
 * V1.4：探活完全在服务端（网关 30s 轮询各上游 /actuator/health），
 * 前端只读网关聚合结果，浏览器不再直连上游——跨域问题随之消失。
 */
async function probeViaGateway(): Promise<void> {
  try {
    const targets = await fetchGatewayHealth()
    for (const t of targets) {
      record(t.id, {
        state: t.status === 'UP' ? 'up' : t.status === 'UNKNOWN' ? 'unknown' : 'down',
        checkedAt: Date.parse(t.checkedAt) || Date.now(),
        detail: t.detail || t.status
      })
    }
  } catch (err) {
    // 网关自身不可达：已登记的目标统一标 down，避免误判在线
    for (const id of Object.keys(state)) {
      record(id, {
        state: 'down',
        checkedAt: Date.now(),
        detail: err instanceof Error ? err.message : '网关不可达'
      })
    }
  }
}

/** 触发一次刷新（不叠加定时器） */
export async function probe(): Promise<void> {
  await probeViaGateway()
}

let timer: ReturnType<typeof setInterval> | null = null

/** 启动 30s 轮询；重复调用不叠加定时器 */
export function startProbing(): void {
  if (timer !== null) return
  void probeViaGateway()
  timer = setInterval(() => void probeViaGateway(), PROBE_INTERVAL_MS)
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
