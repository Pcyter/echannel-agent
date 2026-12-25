package com.nxch.agent.graph.controller;

import com.nxch.agent.graph.workflow.ApprovalDecision;
import com.nxch.agent.graph.workflow.ApprovalWorkflowService;
import com.nxch.agent.graph.workflow.RequirementApprovalGraph;
import com.nxch.agent.graph.workflow.RequirementWorkflowState;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import com.nxch.agent.graph.workflow.WorkflowView;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 需求审批工作流的 HTTP 契约。
 */
class RequirementWorkflowControllerTest {

    /** 记录落库次数的测试工具。 */
    static class StubTools implements RequirementWorkflowTools {
        int persistCount;

        @Override
        public List<String> findSimilarRequirements(String title) {
            return List.of();
        }

        @Override
        public PersistedRequirement persistRequirement(PersistCommand command) {
            persistCount++;
            return new PersistedRequirement("REQ-" + command.workflowId());
        }
    }

    private RequirementWorkflowController controller(StubTools tools) throws Exception {
        RequirementApprovalGraph graph = new RequirementApprovalGraph(tools, MemorySaver.builder().build());
        return new RequirementWorkflowController(
                new ApprovalWorkflowService(graph, java.time.Duration.ofSeconds(30)));
    }

    @Test
    void submitReturnsViewAwaitingApproval() throws Exception {
        RequirementWorkflowController controller = controller(new StubTools());

        WorkflowView view = controller.submit(
                new RequirementWorkflowController.SubmitRequest("wf-http", "标题", "描述", "P1"),
                "trace-http");

        assertThat(view.workflowId()).isEqualTo("wf-http");
        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(view.traceId()).isEqualTo("trace-http");
    }

    @Test
    void decisionResumesWorkflowAndPersists() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);
        controller.submit(new RequirementWorkflowController.SubmitRequest("wf-http-2", "标题", "描述", "P1"), null);

        ResponseEntity<WorkflowView> response = controller.decide("wf-http-2",
                new RequirementWorkflowController.DecisionRequest("APPROVE", ""), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.persistCount).isEqualTo(1);
    }

    @Test
    void invalidDecisionRejectedWithoutResuming() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);
        controller.submit(new RequirementWorkflowController.SubmitRequest("wf-http-3", "标题", "描述", "P1"), null);

        ResponseEntity<WorkflowView> response = controller.decide("wf-http-3",
                new RequirementWorkflowController.DecisionRequest("MAYBE", ""), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("INVALID_DECISION");
        assertThat(response.getBody().failure()).contains("APPROVE");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    void decisionParsingAcceptsLowerCase() throws Exception {
        assertThat(ApprovalDecision.parse("approve")).isEqualTo(ApprovalDecision.APPROVE);
        assertThat(ApprovalDecision.parse(" Modify ")).isEqualTo(ApprovalDecision.MODIFY);
        assertThat(ApprovalDecision.parse("reject")).isEqualTo(ApprovalDecision.REJECT);
        assertThat(ApprovalDecision.parse("无")).isNull();
    }
}
