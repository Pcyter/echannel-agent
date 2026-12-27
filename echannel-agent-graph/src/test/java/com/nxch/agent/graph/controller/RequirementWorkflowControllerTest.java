package com.nxch.agent.graph.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.graph.workflow.ApprovalDecision;
import com.nxch.agent.graph.workflow.ApprovalWorkflowService;
import com.nxch.agent.graph.workflow.RequirementApprovalGraph;
import com.nxch.agent.graph.workflow.RequirementWorkflowState;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import com.nxch.agent.graph.workflow.WorkflowView;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.web.server.ResponseStatusException;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 需求审批工作流的 HTTP 契约。
 */
class RequirementWorkflowControllerTest {

    /** 记录落库次数的测试工具。 */
    static class StubTools implements RequirementWorkflowTools {
        int persistCount;
        int precheckCount;
        String lastReqCode;
        PersistCommand lastPersist;

        @Override
        public List<String> findSimilarRequirements(String title) {
            return List.of();
        }

        @Override
        public PersistedRequirement persistRequirement(PersistCommand command) {
            persistCount++;
            lastPersist = command;
            return new PersistedRequirement("REQ-" + command.workflowId());
        }

        @Override
        public ExistingRequirement precheckExisting(PrecheckCommand command) {
            precheckCount++;
            lastReqCode = command.reqCode();
            return new ExistingRequirement("REQ-EXIST-" + command.reqCode(), command.reqCode(),
                    "REVIEWING", 3);
        }
    }

    private RequirementWorkflowController controller(StubTools tools) throws Exception {
        RequirementApprovalGraph graph = new RequirementApprovalGraph(tools, MemorySaver.builder().build());
        return new RequirementWorkflowController(
                new ApprovalWorkflowService(graph, Duration.ofSeconds(30)));
    }

    @Test
    void submitReturnsViewAwaitingApproval() throws Exception {
        RequirementWorkflowController controller = controller(new StubTools());

        WorkflowView view = controller.submit(
                new RequirementWorkflowController.SubmitRequest("wf-http", "标题", "描述", "P1",
                        null, null, null, "reviewer-1"),
                "trace-http");

        assertThat(view.workflowId()).isEqualTo("wf-http");
        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(view.traceId()).isEqualTo("trace-http");
    }

    @Test
    void newModeWithoutReviewerIsRejectedAsBadRequest() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);

        ResponseStatusException error = Assertions
                .catchThrowableOfType(() -> controller.submit(
                        new RequirementWorkflowController.SubmitRequest("wf-http-no-reviewer", "标题", "描述", "P1"),
                        null, "u-1"),
                        ResponseStatusException.class);

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getReason()).contains("审批人");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    void decisionWithoutIdentityIsRejectedWithoutResuming() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);
        controller.submit(new RequirementWorkflowController.SubmitRequest("wf-http-no-id", "标题", "描述", "P1",
                null, null, null, "reviewer-1"), null);

        ResponseEntity<WorkflowView> response = controller.decide("wf-http-no-id",
                new RequirementWorkflowController.DecisionRequest("APPROVE", ""), "trace-no-id");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(response.getBody().failure()).contains("缺少审批人身份");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    void submitPassesReviewerThroughToPersist() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);
        controller.submit(new RequirementWorkflowController.SubmitRequest(
                "wf-http-reviewer", "标题", "描述", "P1", null, null, null, "reviewer-http"), "trace-http");

        controller.decide("wf-http-reviewer",
                new RequirementWorkflowController.DecisionRequest("APPROVE", ""), "trace-http", "reviewer-http");

        assertThat(tools.lastPersist.reviewer()).isEqualTo("reviewer-http");
    }

    @Test
    void existingModeSubmitsReviewWithoutNewRequirementFields() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);

        WorkflowView view = controller.submit(
                new RequirementWorkflowController.SubmitRequest("wf-http-existing", null, null, "P2",
                        "existing", null, "REQ-CODE-001"),
                "trace-existing", "u-1");

        assertThat(view.reviewMode()).isEqualTo("EXISTING");
        assertThat(view.targetReqCode()).isEqualTo("REQ-CODE-001");
        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(tools.precheckCount).isEqualTo(1);
        assertThat(tools.lastReqCode).isEqualTo("REQ-CODE-001");
        // 评审分支不得新建需求
        assertThat(tools.persistCount).isZero();
    }

    @Test
    void existingModeWithoutTargetIsRejectedAsBadRequest() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);

        ResponseStatusException error = Assertions
                .catchThrowableOfType(() -> controller.submit(
                        new RequirementWorkflowController.SubmitRequest("wf-http-existing-2", null, null, "P2",
                                "existing", " ", null),
                        "trace-existing-2", "u-1"),
                        ResponseStatusException.class);

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getReason()).contains("requirementId").contains("reqCode");
        assertThat(tools.precheckCount).isZero();
    }

    @Test
    void newModeStillRequiresTitleAndDescription() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);

        ResponseStatusException error = Assertions
                .catchThrowableOfType(() -> controller.submit(
                        new RequirementWorkflowController.SubmitRequest("wf-http-new-2", " ", "描述", "P1"),
                        null, "u-1"),
                        ResponseStatusException.class);

        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getReason()).isEqualTo("需求标题不能为空");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    void decisionResumesWorkflowAndPersists() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);
        controller.submit(new RequirementWorkflowController.SubmitRequest("wf-http-2", "标题", "描述", "P1",
                null, null, null, "reviewer-1"), null);

        ResponseEntity<WorkflowView> response = controller.decide("wf-http-2",
                new RequirementWorkflowController.DecisionRequest("APPROVE", ""), null, "reviewer-1");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.persistCount).isEqualTo(1);
    }

    @Test
    void invalidDecisionRejectedWithoutResuming() throws Exception {
        StubTools tools = new StubTools();
        RequirementWorkflowController controller = controller(tools);
        controller.submit(new RequirementWorkflowController.SubmitRequest("wf-http-3", "标题", "描述", "P1",
                null, null, null, "reviewer-1"), null);

        // 例外说明（add-gateway-observability）：断言日志内容需 logback 具体 Logger 挂 ListAppender
        Logger controllerLogger = (Logger) LoggerFactory.getLogger(RequirementWorkflowController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        controllerLogger.addAppender(appender);
        ResponseEntity<WorkflowView> response;
        try {
            response = controller.decide("wf-http-3",
                    new RequirementWorkflowController.DecisionRequest("MAYBE", ""), "trace-invalid");
        } finally {
            controllerLogger.detachAppender(appender);
            appender.stop();
        }

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("INVALID_DECISION");
        assertThat(response.getBody().failure()).contains("APPROVE");
        assertThat(tools.persistCount).isZero();
        List<ILoggingEvent> hits = appender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().startsWith("workflow.decision.invalid"))
                .toList();
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getFormattedMessage())
                .contains("traceId=trace-invalid", "workflowId=wf-http-3", "decision=UNKNOWN")
                .doesNotContain("MAYBE");
    }

    @Test
    void decisionParsingAcceptsLowerCase() throws Exception {
        assertThat(ApprovalDecision.parse("approve")).isEqualTo(ApprovalDecision.APPROVE);
        assertThat(ApprovalDecision.parse(" Modify ")).isEqualTo(ApprovalDecision.MODIFY);
        assertThat(ApprovalDecision.parse("reject")).isEqualTo(ApprovalDecision.REJECT);
        assertThat(ApprovalDecision.parse("无")).isNull();
    }
}
