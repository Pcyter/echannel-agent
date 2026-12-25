package com.nxch.agent.graph.workflow;

import com.alibaba.cloud.ai.graph.GraphRepresentation;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.state.StateSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程只读查询：结构图与执行轨迹。
 *
 * <p>只调用 {@code getGraph} 与 {@code getStateHistory}，不触碰 {@code invoke} /
 * {@code updateState} / {@code withResume}，因此「查看」在实现层就不具备推进流程的能力。</p>
 */
@Component
public class GraphViewQuery {

    /** 结构图标题，渲染后显示在图上。 */
    public static final String DIAGRAM_TITLE = "需求审批工作流";

    private final RequirementApprovalGraph graph;

    public GraphViewQuery(RequirementApprovalGraph graph) {
        this.graph = graph;
    }

    /**
     * 按表示类型取结构图文本。
     *
     * @param type {@code plantuml} 取 PlantUML；其余（含 null）一律取 Mermaid
     */
    public GraphDiagram diagram(String type) {
        GraphRepresentation.Type representationType = "plantuml".equalsIgnoreCase(type)
                ? GraphRepresentation.Type.PLANTUML
                : GraphRepresentation.Type.MERMAID;
        GraphRepresentation representation = graph.compiled().getGraph(representationType, DIAGRAM_TITLE);
        return new GraphDiagram(representationType.name().toLowerCase(), representation.content());
    }

    /**
     * 按流程实例取检查点轨迹；未知实例返回空列表，交由调用方展示「无记录」。
     *
     * @param workflowId 流程实例标识，即 checkpoint 的 threadId
     */
    public List<GraphTraceStep> trace(String workflowId) {
        RunnableConfig config = RunnableConfig.builder().threadId(workflowId).build();
        Collection<StateSnapshot> history = graph.compiled().getStateHistory(config);
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        // getStateHistory 按「新 → 旧」返回；对外按时间顺序（最早一步在前）呈现，
        // 使最后一步的 next 就是流程此刻的待执行节点。
        List<GraphTraceStep> steps = new ArrayList<>(history.size());
        for (StateSnapshot snapshot : history) {
            Map<String, Object> state = snapshot.state() == null
                    ? Map.of()
                    : new LinkedHashMap<>(snapshot.state().data());
            steps.add(new GraphTraceStep(snapshot.node(), snapshot.next(), state));
        }
        Collections.reverse(steps);
        return steps;
    }

    /** 结构图表示：类型名与文本内容。 */
    public record GraphDiagram(String type, String content) {
    }

    /** 轨迹一步：所处节点、下一步节点与当时的状态快照。 */
    public record GraphTraceStep(String node, String next, Map<String, Object> state) {
    }
}
