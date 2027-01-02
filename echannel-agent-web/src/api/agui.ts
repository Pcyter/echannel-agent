import { httpStream, newTraceId } from './http'
import { getCurrentUserId } from '../auth/session'
import type { StreamHandle } from './http'
import type { MemoryChange } from '../types'

/**
 * AG-UI 事件帧契约（前端 ↔ 独立 AgentScope 运行时 :8082）。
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
  /** 若 AG-UI 终态 outcome 透传画像变更，则与 SSE result 使用同一结构。 */
  memoryChanges?: MemoryChange[]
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

/** 把 SSE 帧解析为强类型 AG-UI 事件；非 AG-UI 帧返回 null。 */
export function parseAguiFrame(type: string, data: unknown): AguiEvent | null {
  if (!data || typeof data !== 'object') return null
  const raw = data as Record<string, unknown>
  if (typeof raw.type !== 'string') return null
  return {
    type: raw.type,
    threadId: typeof raw.threadId === 'string' ? raw.threadId : '',
    runId: typeof raw.runId === 'string' ? raw.runId : '',
    messageId: typeof raw.messageId === 'string' ? raw.messageId : null,
    delta: typeof raw.delta === 'string' ? raw.delta : null,
    name: typeof raw.name === 'string' ? raw.name : null,
    value: raw.value && typeof raw.value === 'object' ? (raw.value as Record<string, unknown>) : null,
    outcome: raw.outcome && typeof raw.outcome === 'object'
      ? (raw.outcome as AguiOutcome)
      : null
  }
}

/** 从 RUN_FINISHED.outcome.interrupts[] 提取首条待确认中断。 */
export function extractInterrupt(outcome?: AguiOutcome | null): AguiInterrupt | null {
  const list = outcome?.interrupts
  return Array.isArray(list) && list.length > 0 ? list[0] : null
}

/** AG-UI 流入口：经网关 /api/runtime/agui 转发到独立问答运行时（:8082）。 */
export function aguiStream(
  threadId: string,
  message: string,
  traceId: string,
  taskId: string,
  resume: AguiResume[],
  onEvent: (event: AguiEvent) => void
): StreamHandle {
  return httpStream('/api/runtime/agui', {
    method: 'POST',
    body: {
      threadId,
      runId: taskId,
      message,
      resume,
      value: { traceId }
    },
    userId: getCurrentUserId(),
    traceId,
    taskId,
    timeoutMs: 210_000,
    onEvent: (type, data) => {
      // 后端用 SseEmitter.event().name(event.type()) 设置帧名，兼容事件体里的 type 字段
      const event = parseAguiFrame(type, data)
        ?? parseAguiFrame(type, { ...(data && typeof data === 'object' ? data : {}), type })
      if (event) onEvent(event)
    }
  })
}

/** 生成 AG-UI 线程标识；与会话标识同源以便跨进程恢复记忆。 */
export function newAguiThreadId(sessionId: string): string {
  return sessionId || `thread-${newTraceId()}`
}
