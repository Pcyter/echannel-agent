package com.nxch.agent.graph.workflow;

import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.nxch.agent.graph.dto.WorkflowDtos.GraphDiagram;
import com.nxch.agent.graph.dto.WorkflowDtos.GraphTraceStep;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 流程只读查询：结构图与轨迹的契约。
 */
class GraphViewQueryTest {

    static class StubTools implements RequirementWorkflowTools {
        @Override
        public List<String> findSimilarRequirements(String title) {
            return List.of();
        }

        @Override
        public PersistedRequirement persistRequirement(PersistCommand command) {
            return new PersistedRequirement("REQ-" + command.workflowId());
        }
    }

    private GraphViewQuery query() throws Exception {
        RequirementApprovalGraph graph = new RequirementApprovalGraph(new StubTools(), MemorySaver.builder().build());
        return new GraphViewQuery(graph);
    }

    @Test
    void mermaidDiagramContainsAllNodesAndConditionalExits() throws Exception {
        GraphDiagram diagram = query().diagram("mermaid");

        assertThat(diagram.type()).isEqualTo("mermaid");
        assertThat(diagram.content())
                .startsWith("---")
                .contains("flowchart TD")
                .contains(GraphViewQuery.DIAGRAM_TITLE)
                .contains(RequirementApprovalGraph.NODE_SUBMIT)
                .contains(RequirementApprovalGraph.NODE_ANALYZE)
                .contains(RequirementApprovalGraph.NODE_APPROVAL_OPINION)
                .contains(RequirementApprovalGraph.NODE_PERSIST)
                // 提交阶段的两条条件出口：待补充字段与失败
                .contains("|needs_input|")
                .contains("|failed|")
                .contains("|continue|");
    }

    @Test
    void plantumlDiagramIsCompleteScript() throws Exception {
        GraphDiagram diagram = query().diagram("plantuml");

        assertThat(diagram.type()).isEqualTo("plantuml");
        assertThat(diagram.content())
                .startsWith("@startuml")
                .contains(GraphViewQuery.DIAGRAM_TITLE)
                .contains("usecase \"submit\"")
                .contains("hexagon \"check state\"")
                .contains("\"needs_input\"")
                .contains("@enduml");
    }

    @Test
    void unknownTypeFallsBackToMermaid() throws Exception {
        assertThat(query().diagram("dot").type()).isEqualTo("mermaid");
        assertThat(query().diagram(null).type()).isEqualTo("mermaid");
    }

    @Test
    void traceOfUnknownWorkflowIsEmpty() throws Exception {
        assertThat(query().trace("wf-not-exist")).isEmpty();
    }

    @Test
    void traceDoesNotAdvanceWorkflow() throws Exception {
        RequirementApprovalGraph graph = new RequirementApprovalGraph(new StubTools(), MemorySaver.builder().build());
        GraphViewQuery query = new GraphViewQuery(graph);
        ApprovalWorkflowService service = new ApprovalWorkflowService(graph, Duration.ofSeconds(30));
        service.submit(new ApprovalWorkflowService.SubmitCommand("wf-readonly", "标题", "描述", "P1", "trace-readonly", "reporter-1", "reviewer-1"));

        RunnableConfig config = RunnableConfig.builder().threadId("wf-readonly").build();
        String nextBefore = graph.compiled().stateOf(config).orElseThrow().next();
        assertThat(nextBefore).isEqualTo(RequirementApprovalGraph.NODE_PERSIST);

        List<GraphTraceStep> first = query.trace("wf-readonly");
        List<GraphTraceStep> second = query.trace("wf-readonly");

        // 两次查看结果一致，且按时间顺序覆盖流程起点与三个阶段
        assertThat(first).isNotEmpty().isEqualTo(second);
        assertThat(first).extracting(GraphTraceStep::node)
                .containsExactly(StateGraph.START,
                        RequirementApprovalGraph.NODE_SUBMIT,
                        RequirementApprovalGraph.NODE_ANALYZE,
                        RequirementApprovalGraph.NODE_APPROVAL_OPINION);
        assertThat(first.get(first.size() - 1).next()).isEqualTo(RequirementApprovalGraph.NODE_PERSIST);
        // 查看前后仍停在落库前的中断点，状态仍为待审批
        assertThat(graph.compiled().stateOf(config).orElseThrow().next()).isEqualTo(nextBefore);
        assertThat(first.get(first.size() - 1).state())
                .containsEntry(RequirementWorkflowState.STATUS, RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
    }
}
