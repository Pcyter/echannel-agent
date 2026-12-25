package com.nxch.agent.graph.workflow;

import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 节点与 MCP 工具的最小化绑定契约。
 */
class NodeToolPermissionsTest {

    @Test
    @DisplayName("默认绑定：分析节点只读，落库节点仅落库工具，其余节点无工具")
    void defaultBindingsAreMinimal() {
        NodeToolPermissions permissions = NodeToolPermissions.defaults();

        assertThat(permissions.toolsFor(RequirementApprovalGraph.NODE_SUBMIT)).isEmpty();
        assertThat(permissions.toolsFor(RequirementApprovalGraph.NODE_ANALYZE))
                .containsExactly(NodeToolPermissions.TOOL_QUERY);
        assertThat(permissions.toolsFor(RequirementApprovalGraph.NODE_APPROVAL_OPINION)).isEmpty();
        assertThat(permissions.toolsFor(RequirementApprovalGraph.NODE_PERSIST))
                .containsExactly(NodeToolPermissions.TOOL_PERSIST);
        assertThat(permissions.allows(RequirementApprovalGraph.NODE_ANALYZE,
                NodeToolPermissions.TOOL_PERSIST)).isFalse();
        assertThat(permissions.allows(RequirementApprovalGraph.NODE_PERSIST,
                NodeToolPermissions.TOOL_WRITE_OPINION)).isFalse();
    }

    @Test
    @DisplayName("落库节点未授权写工具：流程进入可读失败态且零写入")
    void unauthorizedWriteToolFailsWithoutPersisting() throws Exception {
        int[] writes = {0};
        RequirementWorkflowTools tools = new RequirementWorkflowTools() {
            @Override
            public List<String> findSimilarRequirements(String title) {
                return List.of();
            }

            @Override
            public PersistedRequirement persistRequirement(PersistCommand command) {
                writes[0]++;
                return new PersistedRequirement("REQ-" + command.workflowId());
            }
        };

        NodeToolPermissions restrictive = NodeToolPermissions.defaults()
                .withNodeTools(RequirementApprovalGraph.NODE_PERSIST, Set.of());
        RequirementApprovalGraph graph = new RequirementApprovalGraph(tools,
                MemorySaver.builder().build(), restrictive);
        ApprovalWorkflowService service = new ApprovalWorkflowService(graph, java.time.Duration.ofSeconds(30));

        service.submit(new ApprovalWorkflowService.SubmitCommand("wf-no-auth", "标题", "描述", "P1", "trace"));
        WorkflowView view = service.decide("wf-no-auth", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("未被授权").doesNotContain("Exception");
        assertThat(view.requirementId()).isEmpty();
        assertThat(writes[0]).isZero();
    }
}
