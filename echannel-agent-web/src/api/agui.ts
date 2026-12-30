import { httpStream, newTraceId } from './http'
import type { StreamHandle } from './http'
import {
  AGUI_EVENTS,
  createAguiPhaseAccumulator,
  normalizeAguiFrame
} from './streamFrames.ts'
import type { AguiInterrupt, AguiOutcome, AguiResume, StreamEffect } from './streamFrames.ts'

export { AGUI_EVENTS, extractInterrupt, parseAguiFrame } from './streamFrames.ts'
export type { AguiEvent, AguiInterrupt, AguiOutcome, AguiResume, StreamEffect } from './streamFrames.ts'

/** AG-UI 流入口：经单体入口 /api/runtime/agui 分发到进程内问答运行时。 */
export function aguiStream(
  threadId: string,
  message: string,
  traceId: string,
  taskId: string,
  resume: AguiResume[],
  onEvent: (effect: StreamEffect) => void
): StreamHandle {
  const accumulator = createAguiPhaseAccumulator()
  return httpStream('/api/runtime/agui', {
    method: 'POST',
    body: {
      threadId,
      runId: taskId,
      message,
      resume,
      value: { traceId }
    },
    userId: 'web-console',
    traceId,
    taskId,
    timeoutMs: 210_000,
    onEvent: (type, data) => {
      // 后端用 SseEmitter.event().name(event.type()) 设置帧名，兼容事件体里的 type 字段
      const effect = normalizeAguiFrame(type, data, accumulator)
      if (Object.keys(effect).length > 0) {
        onEvent(effect)
      }
    }
  })
}

/** 生成 AG-UI 线程标识；与会话标识同源以便跨进程恢复记忆。 */
export function newAguiThreadId(sessionId: string): string {
  return sessionId || `thread-${newTraceId()}`
}
