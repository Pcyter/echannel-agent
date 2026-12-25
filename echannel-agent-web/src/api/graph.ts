import { httpGet, type HttpOptions } from './http'

/**
 * 流程视图只读接口（经网关 /api/graph 前缀转发到 echannel-agent-graph）。
 *
 * 只做查询：不提供任何推进、恢复或修改流程的调用。
 */

/** 结构图表示类型，与后端 GraphRepresentation.Type 对应。 */
export type DiagramType = 'mermaid' | 'plantuml'

export interface GraphDiagram {
  type: DiagramType
  /** 结构图文本；Mermaid 带 YAML front-matter，PlantUML 为完整脚本 */
  content: string
}

export interface GraphTraceStep {
  /** 该检查点所处节点；`__START__` 表示流程起点 */
  node: string
  /** 下一步待执行节点；`__END__` 表示流程结束 */
  next: string
  /** 该步的完整状态快照 */
  state: Record<string, unknown>
}

const BASE = '/api/graph/api/v1/workflows/debug'

/** 取流程结构图文本。 */
export function fetchGraphDiagram(type: DiagramType = 'mermaid', options?: HttpOptions): Promise<GraphDiagram> {
  return httpGet<GraphDiagram>(`${BASE}/diagram?type=${type}`, options)
}

/** 取某个流程实例的执行轨迹；未知实例返回空数组。 */
export function fetchGraphTrace(workflowId: string, options?: HttpOptions): Promise<GraphTraceStep[]> {
  return httpGet<GraphTraceStep[]>(`${BASE}/trace/${encodeURIComponent(workflowId)}`, options)
}
