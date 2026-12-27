package com.nxch.agent.graph.workflow;

import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.alibaba.cloud.ai.graph.checkpoint.savers.file.FileSystemSaver;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 需求审批状态图的节点推进、人工中断与恢复行为。
 */
class RequirementApprovalGraphTest {

    /** 记录节点触达顺序与落库次数的测试工具。 */
    static class RecordingTools implements RequirementWorkflowTools {

        final List<String> calls = new ArrayList<>();
        final Map<String, PersistedRequirement> persisted = new ConcurrentHashMap<>();
        final Map<String, TransitionResult> transitions = new ConcurrentHashMap<>();
        RuntimeException readFailure;
        RuntimeException writeFailure;
        RuntimeException transitionFailure;
        String precheckStatus = "REVIEWING";
        int precheckVersion = 1;
        private TransitionCommand lastTransition;

        TransitionCommand lastTransitionCommand() {
            return lastTransition;
        }

        private PersistCommand lastPersist;

        PersistCommand lastPersistCommand() {
            return lastPersist;
        }

        @Override
        public List<String> findSimilarRequirements(String title) {
            calls.add("analyze");
            if (readFailure != null) {
                throw readFailure;
            }
            return List.of("历史需求A");
        }

        @Override
        public PersistedRequirement persistRequirement(PersistCommand command) {
            calls.add("persist");
            lastPersist = command;
            if (writeFailure != null) {
                throw writeFailure;
            }
            return persisted.computeIfAbsent(command.workflowId(), key ->
                    new PersistedRequirement("REQ-" + key));
        }

        @Override
        public ExistingRequirement precheckExisting(PrecheckCommand command) {
            calls.add("precheck");
            return new ExistingRequirement(command.requirementId(), command.reqCode(),
                    precheckStatus, precheckVersion);
        }

        @Override
        public TransitionResult transitionExisting(TransitionCommand command) {
            calls.add("transition");
            lastTransition = command;
            if (transitionFailure != null) {
                throw transitionFailure;
            }
            String status = "reject".equals(command.action()) ? "REJECTED" : "SCHEDULED";
            TransitionResult result = new TransitionResult(command.requirementId(), command.reqCode(),
                    status, command.expectedVersion() + 1);
            transitions.put(command.workflowId(), result);
            return result;
        }
    }

    private ApprovalWorkflowService service(RequirementWorkflowTools tools,
                                            com.alibaba.cloud.ai.graph.checkpoint.BaseCheckpointSaver saver)
            throws GraphStateException {
        return new ApprovalWorkflowService(
                new RequirementApprovalGraph(tools, saver), java.time.Duration.ofSeconds(30));
    }

    private ApprovalWorkflowService memoryService(RequirementWorkflowTools tools)
            throws GraphStateException {
        return service(tools, MemorySaver.builder().build());
    }

    @Test
    @DisplayName("空意见驳回：停在失败提示态但不落库，再次提交决策可恢复")
    void blankRemarkRejectStaysInterruptedAndRecovers() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-blank", "标题", "描述", "P1", "trace"));

        // 空意见：decide 不推进（视图仍在中断态），给出可读提示
        WorkflowView blank = service.decide("wf-blank", ApprovalDecision.REJECT, "  ", "trace-2");
        assertThat(blank.failure()).contains("驳回原因").contains("驳回");
        assertThat(tools.calls).doesNotContain("persist");
        assertThat(tools.persisted).isEmpty();

        // 补意见后再次提交：驳回成功且零落库
        WorkflowView rejected = service.decide("wf-blank", ApprovalDecision.REJECT, "信息不足", "trace-3");
        assertThat(rejected.status()).isEqualTo(RequirementWorkflowState.STATUS_REJECTED);
        assertThat(rejected.approvalOpinion()).isEqualTo("信息不足");
        assertThat(tools.persisted).isEmpty();
        assertThat(tools.calls).doesNotContain("persist");
    }

    @Test
    @DisplayName("既有需求评审：编码入口 → 预检 → 意见 → 中断 → 驳回流转且不落需求")
    void existingRequirementReviewFlow() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView submitted = service.submit(
                new ApprovalWorkflowService.SubmitCommand("wf-exist", null, null, null, "trace-1"),
                new ApprovalWorkflowService.ReviewTarget("8", "REQ-20261223-0001"));

        assertThat(submitted.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(submitted.reviewMode()).isEqualTo(RequirementWorkflowState.MODE_EXISTING);
        assertThat(submitted.targetReqCode()).isEqualTo("REQ-20261223-0001");
        assertThat(submitted.analysis()).contains("REVIEWING");
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.persisted).isEmpty();

        // 8.1：既有评审驳回也必须带意见
        WorkflowView blank = service.decide("wf-exist", ApprovalDecision.REJECT, "", "trace-2");
        assertThat(blank.failure()).contains("驳回原因");
        assertThat(tools.calls).containsExactly("precheck");

        // 带意见驳回：走 transition，不落需求
        WorkflowView rejected = service.decide("wf-exist", ApprovalDecision.REJECT, "范围不清晰", "trace-3");
        assertThat(rejected.status()).isEqualTo(RequirementWorkflowState.STATUS_REJECTED);
        assertThat(rejected.approvalOpinion()).isEqualTo("范围不清晰");
        assertThat(tools.calls).containsExactly("precheck", "transition");
        assertThat(tools.persisted).isEmpty();
    }

    @Test
    @DisplayName("既有需求评审通过：流转成功且可回读目标标识")
    void existingRequirementReviewApproves() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand("wf-exist-ok", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("9", "REQ-20261223-0002"));

        WorkflowView approved = service.decide("wf-exist-ok", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(approved.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(approved.requirementId()).isEqualTo("9");
        assertThat(approved.targetReqCode()).isEqualTo("REQ-20261223-0002");
        assertThat(tools.calls).containsExactly("precheck", "transition");
        assertThat(tools.persisted).isEmpty();
    }

    @Test
    @DisplayName("既有需求评审：预检后同口径委托分析，意见引用委托结论且不落需求")
    void existingRequirementReviewDelegatesAnalysis() throws Exception {
        RecordingTools tools = new RecordingTools();
        int[] calls = {0};
        RequirementAnalysisDelegator delegator = command -> {
            calls[0]++;
            assertThat(command.title()).contains("REQ-20261223-0001");
            assertThat(command.description()).contains("REVIEWING");
            return new com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis(
                    "COMPLETED", "既有需求范围与验收口径需确认", List.of("验收口径缺失"),
                    List.of("补充验收标准"), "a2a-analyze-wf-exist-delegate");
        };
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), delegator);

        WorkflowView submitted = service.submit(
                new ApprovalWorkflowService.SubmitCommand(
                        "wf-exist-delegate", null, null, null, "t", "user-1"),
                new ApprovalWorkflowService.ReviewTarget("8", "REQ-20261223-0001"));

        assertThat(submitted.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(submitted.analysis()).contains("验收口径缺失").contains("补充验收标准");
        assertThat(submitted.approvalOpinion()).contains("既有需求范围与验收口径需确认");
        assertThat(calls[0]).isEqualTo(1);
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.persisted).isEmpty();
    }

    @Test
    @DisplayName("既有需求评审委托失败：FAILED 可读、保留任务标识且零流转")
    void existingRequirementReviewDelegationFailure() throws Exception {
        RecordingTools tools = new RecordingTools();
        RequirementAnalysisDelegator delegator = command -> {
            throw new A2aDelegationException(
                    "需求分析需要写操作授权，已停止本次委托，请确认只读授权配置后重试",
                    "a2a-analyze-wf-exist-fail");
        };
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), delegator);

        WorkflowView view = service.submit(
                new ApprovalWorkflowService.SubmitCommand("wf-exist-fail", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("8", "REQ-20261223-0001"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("需要写操作授权").doesNotContain("Exception");
        assertThat(view.approvalOpinion()).isEmpty();
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.transitions).isEmpty();
    }

    @Test
    @DisplayName("既有需求非 REVIEWING：预检拒绝且零流转")
    void existingRequirementNotReviewingIsRejected() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.precheckStatus = "SCHEDULED";
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(
                new ApprovalWorkflowService.SubmitCommand("wf-exist-st", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("10", "REQ-20261223-0003"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("SCHEDULED").contains("评审");
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.transitions).isEmpty();
    }

    @Test
    @DisplayName("既有需求版本过期：预检刷新版本后按最新版本流转")
    void existingRequirementVersionRefresh() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.precheckVersion = 7;
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand("wf-ver", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("11", "REQ-20261223-0004"));

        WorkflowView approved = service.decide("wf-ver", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(approved.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.lastTransitionCommand().expectedVersion()).isEqualTo(7);
        assertThat(tools.calls).containsExactly("precheck", "transition");
    }

    @Test
    @DisplayName("旧流程字段不变：新建模式视图不出现既有评审标识")
    void newFlowKeepsLegacyFields() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-legacy", "标题", "描述", "P1", "trace"));

        assertThat(view.reviewMode()).isEqualTo(RequirementWorkflowState.MODE_NEW);
        assertThat(view.targetRequirementId()).isEmpty();
        assertThat(view.targetReqCode()).isEmpty();
        assertThat(view.analysis()).contains("历史需求A");
        assertThat(view.approvalOpinion()).contains("同意立项");
    }

    @Test
    @DisplayName("提交后推进到人工中断点：提交与分析阶段执行，落库未执行")
    void submitStopsAtHumanApproval() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-1", "手机号实名优化", "调整实名流程", "P1", "trace-1"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(view.approvalOpinion()).contains("同意立项");
        assertThat(view.analysis()).contains("历史需求A");
        assertThat(view.requirementId()).isEmpty();
        assertThat(tools.calls).containsExactly("analyze");
    }

    @Test
    @DisplayName("新建提交时显式指定的审批人随落库命令透传到数据面")
    void reviewerIsPassedThroughToPersist() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-reviewer", "标题", "描述", "P1", "trace", "reporter-1", "reviewer-1"));

        WorkflowView view = service.decide("wf-reviewer", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.lastPersistCommand().reviewer()).isEqualTo("reviewer-1");
        assertThat(tools.lastPersistCommand().userId()).isEqualTo("reporter-1");
    }

    @Test
    @DisplayName("批准：落库使用生成的审批意见")
    void approvePersistsWithGeneratedOpinion() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-approve", "标题", "描述", "P1", "trace"));

        WorkflowView view = service.decide("wf-approve", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(view.requirementId()).isEqualTo("REQ-wf-approve");
        assertThat(view.approvalOpinion()).contains("同意立项");
        assertThat(tools.calls).containsExactly("analyze", "persist");
    }

    @Test
    @DisplayName("修改意见：落库使用人工修改后的审批意见")
    void modifyPersistsWithHumanOpinion() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-modify", "标题", "描述", "P1", "trace"));

        WorkflowView view = service.decide("wf-modify", ApprovalDecision.MODIFY,
                "同意立项，但需补充灰度方案。", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(view.approvalOpinion()).isEqualTo("同意立项，但需补充灰度方案。");
        assertThat(tools.calls).containsExactly("analyze", "persist");
    }

    @Test
    @DisplayName("驳回：不落库，流程终止于 REJECTED")
    void rejectDoesNotPersist() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-reject", "标题", "描述", "P1", "trace"));

        WorkflowView view = service.decide("wf-reject", ApprovalDecision.REJECT, "信息不足", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_REJECTED);
        assertThat(view.requirementId()).isEmpty();
        assertThat(tools.calls).containsExactly("analyze");
    }

    @Test
    @DisplayName("重复恢复幂等：同一流程再次提交决策只产生一条需求")
    void repeatedDecisionIsIdempotent() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-idem", "标题", "描述", "P1", "trace"));

        WorkflowView first = service.decide("wf-idem", ApprovalDecision.APPROVE, "", "trace-2");
        WorkflowView second = service.decide("wf-idem", ApprovalDecision.APPROVE, "", "trace-3");

        assertThat(first.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(second.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(second.requirementId()).isEqualTo(first.requirementId());
        assertThat(tools.persisted).hasSize(1);
        assertThat(tools.calls.stream().filter("persist"::equals)).hasSize(1);
    }

    @Test
    @DisplayName("缺少必填字段时停在提交阶段并列出待补充字段")
    void missingFieldsStopsAtSubmit() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-missing", "  ", "", "P1", "trace"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_NEEDS_INPUT);
        assertThat(view.missingFields()).containsExactly("需求标题", "需求描述");
        assertThat(tools.calls).isEmpty();
    }

    @Test
    @DisplayName("查询失败时诚实降级：状态 FAILED 且不泄露异常类名")
    void readFailureDegradesHonestly() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.readFailure = new IllegalStateException("db://internal-host:5432 unreachable");
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-fail-read", "标题", "描述", "P1", "trace"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("查询").contains("请稍后重试");
        assertThat(view.failure()).doesNotContain("IllegalStateException").doesNotContain("db://");
    }

    @Test
    @DisplayName("既有评审流转被业务拒绝：中文原因透给用户，内部细节不透出")
    void existingReviewTransitionFailureReasonIsReadable() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.transitionFailure = new IllegalStateException("仅审批人可执行");
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand("wf-exist-reject-1", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("263", "REQ-20261227-0066"));

        WorkflowView view = service.decide("wf-exist-reject-1", ApprovalDecision.APPROVE, "", "t2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("需求流转未成功").contains("仅审批人可执行");

        RecordingTools leaky = new RecordingTools();
        leaky.transitionFailure = new IllegalStateException("db://internal-host:5432 unreachable");
        ApprovalWorkflowService other = memoryService(leaky);
        other.submit(new ApprovalWorkflowService.SubmitCommand("wf-exist-reject-2", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("263", "REQ-20261227-0066"));

        WorkflowView hidden = other.decide("wf-exist-reject-2", ApprovalDecision.APPROVE, "", "t2");

        assertThat(hidden.failure()).contains("请稍后重试").doesNotContain("internal-host");
    }

    @Test
    @DisplayName("落库失败时诚实降级：状态 FAILED 且不泄露异常类名")
    void writeFailureDegradesHonestly() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.writeFailure = new IllegalStateException("db://internal-host:5432 unreachable");
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-fail-write", "标题", "描述", "P1", "trace"));

        WorkflowView view = service.decide("wf-fail-write", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("落库").contains("请稍后重试");
        assertThat(view.failure()).doesNotContain("Exception");
    }

    @Test
    @DisplayName("文件检查点：服务重启后可从快照恢复并继续落库")
    void fileCheckpointSurvivesRestart(@TempDir Path folder) throws Exception {
        RecordingTools firstTools = new RecordingTools();

        ApprovalWorkflowService before = service(firstTools, FileSystemSaver.builder()
                .targetFolder(folder).build());
        before.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-restart", "标题", "描述", "P1", "trace"));

        // 模拟服务重启：新建 saver 与 service，但沿用同一检查点目录
        RecordingTools secondTools = new RecordingTools();
        ApprovalWorkflowService after = service(secondTools, FileSystemSaver.builder()
                .targetFolder(folder).build());

        WorkflowView view = after.decide("wf-restart", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(view.requirementId()).isEqualTo("REQ-wf-restart");
        assertThat(secondTools.calls).containsExactly("persist");
    }

    @Test
    @DisplayName("未知流程查看返回空视图而不抛错")
    void unknownWorkflowReturnsEmptyView() throws Exception {
        ApprovalWorkflowService service = memoryService(new RecordingTools());

        WorkflowView view = service.view("wf-not-exist");

        assertThat(view.workflowId()).isEqualTo("wf-not-exist");
        assertThat(view.status()).isEmpty();
        assertThat(view.approvalOpinion()).isEmpty();
    }

    private ApprovalWorkflowService delegatedService(
            RequirementWorkflowTools tools,
            com.alibaba.cloud.ai.graph.checkpoint.BaseCheckpointSaver saver,
            RequirementAnalysisDelegator delegator) throws GraphStateException {
        return new ApprovalWorkflowService(
                new RequirementApprovalGraph(tools, saver, NodeToolPermissions.defaults(), delegator),
                java.time.Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("委托分析成功：审批意见基于分析摘要、断点批准落库且不重复委托")
    void delegatedAnalysisFlow() throws Exception {
        RecordingTools tools = new RecordingTools();
        int[] calls = {0};
        RequirementAnalysisDelegator delegator = command -> {
            calls[0]++;
            assertThat(command.workflowId()).isEqualTo("wf-delegate");
            assertThat(command.userId()).isEqualTo("user-1");
            return new com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis(
                    "COMPLETED", "渠道酬金对账建议补充对账周期", List.of("口径不齐"),
                    List.of("明确字段"), "a2a-analyze-wf-delegate");
        };
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), delegator);

        WorkflowView submitted = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-delegate", "标题", "描述", "P1", "trace-1", "user-1"));
        assertThat(submitted.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(submitted.analysis()).contains("渠道酬金对账建议补充对账周期")
                .contains("口径不齐").contains("明确字段")
                // 本地历史需求作为只读补充拼在委托结论之后
                .contains("参考历史需求：历史需求A");
        assertThat(submitted.approvalOpinion()).contains("渠道酬金对账建议补充对账周期");
        assertThat(tools.calls).containsExactly("analyze");
        assertThat(calls[0]).isEqualTo(1);

        WorkflowView persisted = service.decide("wf-delegate", ApprovalDecision.APPROVE, "", "trace-2");
        assertThat(persisted.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.persisted).hasSize(1);
        assertThat(calls[0]).isEqualTo(1);
    }

    @Test
    @DisplayName("委托失败：FAILED 可读、保留任务标识、不生成审批意见且不落库")
    void delegationFailureDegradesHonestly() throws Exception {
        RecordingTools tools = new RecordingTools();
        RequirementAnalysisDelegator delegator = command -> {
            throw new A2aDelegationException("需求分析能力暂不可用，请稍后重试",
                    "a2a-analyze-wf-fail");
        };
        RequirementApprovalGraph graph = new RequirementApprovalGraph(
                tools, MemorySaver.builder().build(), NodeToolPermissions.defaults(), delegator);
        ApprovalWorkflowService service = new ApprovalWorkflowService(graph, java.time.Duration.ofSeconds(30));

        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-fail", "标题", "描述", "P1", "trace-1"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("需求分析能力暂不可用").doesNotContain("Exception");
        assertThat(view.approvalOpinion()).isEmpty();
        assertThat(tools.persisted).isEmpty();
        assertThat(tools.calls).doesNotContain("persist");

        // 检查点保留委托任务标识与分析摘要字段，便于排查且不推进流程
        GraphViewQuery query = new GraphViewQuery(graph);
        assertThat(query.trace("wf-fail"))
                .anySatisfy(step -> assertThat(step.state())
                        .containsEntry(RequirementWorkflowState.DELEGATED_TASK_ID, "a2a-analyze-wf-fail")
                        .containsEntry(RequirementWorkflowState.STATUS, RequirementWorkflowState.STATUS_FAILED));
    }

    @Test
    @DisplayName("委托失败后按同一 workflowId 重提：流程会再调一次委托端口，由适配器先 GetTask 复用远端结果")
    void delegationFailureRecoversOnSameWorkflowId() throws Exception {
        RecordingTools tools = new RecordingTools();
        int[] calls = {0};
        RequirementAnalysisDelegator delegator = command -> {
            calls[0]++;
            if (calls[0] == 1) {
                throw new A2aDelegationException("需求分析能力暂不可用，请稍后重试",
                        "a2a-analyze-wf-recover");
            }
            return new com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis(
                    "COMPLETED", "重试后分析完成", List.of(), List.of(), "a2a-analyze-wf-recover");
        };
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), delegator);

        WorkflowView failed = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-recover", "标题", "描述", "P1", "trace-1"));
        assertThat(failed.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);

        WorkflowView recovered = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-recover", "标题", "描述", "P1", "trace-2"));
        assertThat(recovered.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(recovered.approvalOpinion()).contains("重试后分析完成");
        assertThat(calls[0]).isEqualTo(2);
    }

    @Test
    @DisplayName("委托关闭时回退本地只读分析")
    void disabledDelegatorFallsBackToLocalQuery() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), RequirementAnalysisDelegator.disabled());

        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-local", "标题", "描述", "P1", "trace-1"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(view.analysis()).contains("历史需求A");
        assertThat(tools.calls).contains("analyze");
    }
}
