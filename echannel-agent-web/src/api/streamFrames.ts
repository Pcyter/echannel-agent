import type { ChatResponse, ThinkingStep } from '../types.ts'

/**
 * AG-UI 事件帧契约（前端 ↔ 单体入口 /api/runtime/agui 后的问答运行时）。
 * 仅承载面向用户的中文摘要与恢复字段，不解析原始思维链或工具入参原文。
 */
export interface AguiEvent {
  type: string
  threadId: string
  runId: string
  messageId?: string | null
  delta?: string | null
  name?: string | null
  value?: Record<string, unknown> | null
  outcome?: AguiOutcome | null
}

export interface AguiInterrupt {
  interruptId: string
  phase: string
  prompt: string
  options: string[]
}

export interface AguiResume {
  interruptId: string
  decision: string
  opinion?: string
}

export interface AguiOutcome {
  status?: string
  traceId?: string
  interrupts?: AguiInterrupt[]
  resume?: AguiResume[]
}

export const AGUI_EVENTS = {
  RUN_STARTED: 'RUN_STARTED',
  RUN_FINISHED: 'RUN_FINISHED',
  RUN_ERROR: 'RUN_ERROR',
  REASONING_MESSAGE_START: 'REASONING_MESSAGE_START',
  REASONING_MESSAGE_CONTENT: 'REASONING_MESSAGE_CONTENT',
  REASONING_MESSAGE_END: 'REASONING_MESSAGE_END',
  TEXT_MESSAGE_START: 'TEXT_MESSAGE_START',
  TEXT_MESSAGE_CONTENT: 'TEXT_MESSAGE_CONTENT',
  TEXT_MESSAGE_END: 'TEXT_MESSAGE_END',
  TOOL_CALL_START: 'TOOL_CALL_START',
  TOOL_CALL_END: 'TOOL_CALL_END',
  CUSTOM: 'CUSTOM'
} as const

/** 单帧归一化后的渲染效果；缺省字段表示本帧不产生该副作用。 */
export interface StreamEffect {
  /** 逐条追加的思考阶段 */
  thinking?: ThinkingStep
  /** AG-UI CUSTOM 阶段帧：回填最近一条思考阶段的标识与序号 */
  phase?: { phase: string; seq: number }
  /** 助手正文增量，按到达顺序追加 */
  textDelta?: string
  /** 最终结果元信息（默认 SSE result / AG-UI RUN_FINISHED） */
  meta?: ChatResponse
  /** AG-UI 运行结束结果（含中断与追踪信息） */
  outcome?: AguiOutcome | null
  /** AG-UI 写操作确认中断 */
  interrupt?: AguiInterrupt | null
  /** 错误帧 */
  error?: { message: string; traceId?: string }
  /** 加载态文案更新 */
  loading?: string
  /** 是否收到后端有效帧（用于建连失败回退判定） */
  received?: boolean
  /** 是否标志本轮结束（用于避免重复回退） */
  finished?: boolean
}

export interface SseFrame {
  event: string
  data: unknown
}

/** 解析单个 SSE 帧块：忽略 `:` 注释心跳帧，data 尝试 JSON 解析。 */
export function parseSseBlock(block: string): SseFrame | null {
  let event = 'message'
  const dataLines: string[] = []
  for (const line of block.split('\n')) {
    if (line.startsWith(':')) {
      continue
    }
    if (line.startsWith('event:')) {
      event = line.slice('event:'.length).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice('data:'.length).trim())
    }
  }
  if (dataLines.length === 0) {
    return null
  }
  const raw = dataLines.join('\n')
  let parsed: unknown = raw
  try {
    parsed = JSON.parse(raw)
  } catch {
    // 非 JSON 帧按原字符串透传
  }
  return { event, data: parsed }
}

function asRecord(data: unknown): Record<string, unknown> | null {
  return data && typeof data === 'object' && !Array.isArray(data)
    ? (data as Record<string, unknown>)
    : null
}

/** 默认 SSE：thinking / result / error 三类帧；未知帧与心跳返回空效果。 */
export function normalizeChatStreamFrame(event: string, data: unknown): StreamEffect {
  if (event === 'thinking') {
    const raw = asRecord(data)
    if (!raw) return {}
    const step: ThinkingStep = {
      seq: typeof raw.seq === 'number' ? raw.seq : 0,
      phase: typeof raw.phase === 'string' && raw.phase ? raw.phase : 'ANSWER',
      summary: typeof raw.summary === 'string' ? raw.summary : '',
      elapsedMs: typeof raw.elapsedMs === 'number' ? raw.elapsedMs : 0
    }
    return { thinking: step, loading: step.summary, received: true }
  }
  if (event === 'result') {
    const raw = asRecord(data)
    if (!raw || typeof raw.text !== 'string') return {}
    return { meta: data as ChatResponse, loading: '', received: true, finished: true }
  }
  if (event === 'error') {
    const raw = asRecord(data)
    return {
      error: {
        message: typeof raw?.message === 'string' ? raw.message : '本次未能完成，请稍后重试。',
        traceId: typeof raw?.traceId === 'string' ? raw.traceId : undefined
      },
      loading: '',
      received: true,
      finished: true
    }
  }
  return {}
}

/** 把 SSE 帧解析为强类型 AG-UI 事件；非 AG-UI 帧返回 null。 */
export function parseAguiFrame(type: string, data: unknown): AguiEvent | null {
  const raw = asRecord(data)
  if (!raw || typeof raw.type !== 'string') return null
  return {
    type: raw.type,
    threadId: typeof raw.threadId === 'string' ? raw.threadId : '',
    runId: typeof raw.runId === 'string' ? raw.runId : '',
    messageId: typeof raw.messageId === 'string' ? raw.messageId : null,
    delta: typeof raw.delta === 'string' ? raw.delta : null,
    name: typeof raw.name === 'string' ? raw.name : null,
    value: raw.value && typeof raw.value === 'object' ? (raw.value as Record<string, unknown>) : null,
    outcome: raw.outcome && typeof raw.outcome === 'object' ? (raw.outcome as AguiOutcome) : null
  }
}

/** 从 RUN_FINISHED.outcome.interrupts[] 提取首条待确认中断。 */
export function extractInterrupt(outcome?: AguiOutcome | null): AguiInterrupt | null {
  const list = outcome?.interrupts
  return Array.isArray(list) && list.length > 0 ? list[0] : null
}

/** AG-UI 阶段累积器：把 REASONING_MESSAGE_CONTENT 与 CUSTOM(phase,seq) 配对为同一条阶段。 */
export function createAguiPhaseAccumulator() {
  const customs = new Map<number, string>()
  const steps = new Map<number, ThinkingStep>()
  const emitted = new Set<string>()
  let seq = 0

  return {
    /** 消费阶段内容帧；返回唯一一条待追加思考阶段，重复 messageId 返回空。 */
    content(messageId: string | null | undefined, delta: string): ThinkingStep | null {
      const key = messageId ?? `reasoning-delta-${++seq}`
      if (emitted.has(key)) return null
      emitted.add(key)
      const parsedSeq = /^reasoning-(\d+)$/.exec(key ?? '')
      const customSeq = parsedSeq ? Number(parsedSeq[1]) : ++seq
      const step: ThinkingStep = {
        seq: customSeq,
        phase: customs.get(customSeq) ?? 'ANSWER',
        summary: delta,
        elapsedMs: 0
      }
      steps.set(customSeq, step)
      return step
    },
    /** 记录 CUSTOM 阶段帧；仅回填已产出阶段的标识，不新增思考条目。 */
    custom(phase: string | null | undefined, customSeq: number | null | undefined): { phase: string; seq: number } | null {
      if (!phase || typeof customSeq !== 'number') return null
      customs.set(customSeq, phase)
      const step = steps.get(customSeq)
      if (step) {
        step.phase = phase
        step.seq = customSeq
      }
      return { phase, seq: customSeq }
    }
  }
}

export type AguiPhaseAccumulator = ReturnType<typeof createAguiPhaseAccumulator>

/** AG-UI 全帧归一化；未知/扩展事件返回空效果，不拼入正文。 */
export function normalizeAguiFrame(
  event: string,
  data: unknown,
  accumulator: AguiPhaseAccumulator = createAguiPhaseAccumulator()
): StreamEffect {
  const parsed = parseAguiFrame(event, data)
    ?? parseAguiFrame(event, { ...(asRecord(data) ?? {}), type: event })
  if (!parsed) return {}

  switch (parsed.type) {
    case AGUI_EVENTS.RUN_STARTED:
      return { loading: '正在理解并处理…', received: true }
    case AGUI_EVENTS.REASONING_MESSAGE_CONTENT: {
      if (!parsed.delta) return { received: true }
      const step = accumulator.content(parsed.messageId, parsed.delta)
      if (!step) return { received: true }
      return { thinking: step, loading: step.summary, received: true }
    }
    case AGUI_EVENTS.CUSTOM: {
      if (parsed.name !== 'phase') return {}
      const value = parsed.value ?? {}
      const phase = typeof value.phase === 'string' ? value.phase : null
      const seq = typeof value.seq === 'number' ? value.seq : null
      const matched = accumulator.custom(phase, seq)
      return matched ? { phase: matched, received: true } : {}
    }
    case AGUI_EVENTS.TEXT_MESSAGE_CONTENT:
      return parsed.delta ? { textDelta: parsed.delta, received: true } : { received: true }
    case AGUI_EVENTS.REASONING_MESSAGE_START:
    case AGUI_EVENTS.REASONING_MESSAGE_END:
    case AGUI_EVENTS.TEXT_MESSAGE_START:
    case AGUI_EVENTS.TEXT_MESSAGE_END:
      return { received: true }
    case AGUI_EVENTS.TOOL_CALL_START:
      return { loading: '正在执行动作…', received: true }
    case AGUI_EVENTS.TOOL_CALL_END:
      return { loading: '正在查看结果…', received: true }
    case AGUI_EVENTS.RUN_FINISHED:
      return {
        interrupt: extractInterrupt(parsed.outcome),
        outcome: parsed.outcome,
        loading: '',
        received: true,
        finished: true
      }
    case AGUI_EVENTS.RUN_ERROR:
      return {
        error: {
          message: parsed.delta || '问答服务暂不可用，请稍后重试。',
          traceId: typeof parsed.outcome?.traceId === 'string' ? parsed.outcome.traceId : undefined
        },
        loading: '',
        received: true,
        finished: true
      }
    default:
      return {}
  }
}
