import { httpRaw, type HttpOptions } from './http'

/**
 * 需求审批工作流写入口（经网关 /api/graph 前缀转发到 echannel-agent-graph :8085）。
 *
 * 两段式：提交只推进到人工中断点并返回待审批结果，审批人给出决策后再恢复流程。
 * 构建期开关 `VITE_WORKFLOW_WRITE_PATH=on` 打开；关闭时控制台保持直连数据面。
 */

/** 写入口开关：仅 `on`（大小写不敏感）为开启，其余一律关闭。 */
export const WORKFLOW_WRITE_ENABLED: boolean =
  String((import.meta.env.VITE_WORKFLOW_WRITE_PATH as string | undefined) ?? '').trim().toLowerCase() === 'on'

/** 工作流端点根：网关剥离 /api/graph 前缀后到达 graph 服务。 */
export const WORKFLOW_BASE = '/api/graph/api/v1/workflows/requirements'

/** 流程视图，字段与后端 WorkflowView 一一对应。 */
export interface WorkflowView {
  workflowId: string
  /** SUBMITTED / NEEDS_INPUT / ANALYZED / AWAITING_APPROVAL / PERSISTED / REJECTED / FAILED / INVALID_DECISION */
  status: string
  missingFields: string[]
  analysis: string
  approvalOpinion: string
  requirementId: string
  failure: string
  traceId: string
  reviewMode: string
  targetRequirementId: string
  targetReqCode: string
}

export type WorkflowDecision = 'APPROVE' | 'MODIFY' | 'REJECT'

/** 新建提交入参（既有需求评审时 title/description/priority/reviewer 可空）。 */
export interface WorkflowSubmitRequest {
  workflowId: string
  title?: string
  description?: string
  priority?: string
  /** `existing` 表示既有需求评审 */
  mode?: 'existing'
  requirementId?: string
  reqCode?: string
  /** 抽屉携带的版本，用于预检拦截“停留期间已被他人修改” */
  version?: number
  reviewer?: string
}

/** 生成流程标识：`wf-<uuid>`，由前端持有，断线或超时用同一标识重提以保证幂等。 */
export function newWorkflowId(): string {
  const uuid =
    typeof crypto !== 'undefined' && 'randomUUID' in crypto
      ? crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(16).slice(2)}`
  return `wf-${uuid}`
}

/** 同一意图的流程标识登记表：重试命中同一条记录，不产生第二个流程。 */
const intentWorkflowIds = new Map<string, string>()

/** 取该意图的流程标识；首次调用生成并登记，重试复用同一标识。 */
export function workflowIdFor(intentKey: string): string {
  const existing = intentWorkflowIds.get(intentKey)
  if (existing) {
    return existing
  }
  const created = newWorkflowId()
  intentWorkflowIds.set(intentKey, created)
  return created
}

/** 流程走到终点（落库或驳回）后释放意图标识，下一次操作重新生成。 */
export function releaseWorkflowId(intentKey: string): void {
  intentWorkflowIds.delete(intentKey)
}

/** 提交需求并推进到人工中断点。 */
export function submitWorkflow(
  body: WorkflowSubmitRequest,
  options?: HttpOptions
): Promise<WorkflowView> {
  return httpRaw<WorkflowView>(WORKFLOW_BASE, { ...options, method: 'POST', body })
}

/** 查询流程当前状态与轨迹（只读，不推进流程）。 */
export function getWorkflow(workflowId: string, options?: HttpOptions): Promise<WorkflowView> {
  return httpRaw<WorkflowView>(`${WORKFLOW_BASE}/${encodeURIComponent(workflowId)}`, {
    ...options,
    method: 'GET'
  })
}

/** 提交人工决策并从中断点恢复。 */
export function decideWorkflow(
  workflowId: string,
  decision: { decision: WorkflowDecision; opinion?: string },
  options?: HttpOptions
): Promise<WorkflowView> {
  return httpRaw<WorkflowView>(
    `${WORKFLOW_BASE}/${encodeURIComponent(workflowId)}/decision`,
    { ...options, method: 'POST', body: decision }
  )
}
