package com.nxch.agent.graph.workflow;

import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.alibaba.cloud.ai.graph.checkpoint.savers.file.FileSystemSaver;
import com.alibaba.cloud.ai.graph.checkpoint.BaseCheckpointSaver;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;
import com.nxch.agent.graph.dto.WorkflowDtos.WorkflowView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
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
        RuntimeException precheckFailure;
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
            if (precheckFailure != null) {
                throw precheckFailure;
            }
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
                                            BaseCheckpointSaver saver)
            throws GraphStateException {
        return new ApprovalWorkflowService(
                new RequirementApprovalGraph(tools, saver), Duration.ofSeconds(30));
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
        service.submit(newCmd(
                "wf-blank", "标题", "描述", "P1", "trace"));

        // 空意见：decide 不推进（视图仍在中断态），给出可读提示
        WorkflowView blank = decideWith(service, "wf-blank", ApprovalDecision.REJECT, "  ", "trace-2");
        assertThat(blank.failure()).contains("驳回原因").contains("驳回");
        assertThat(tools.calls).doesNotContain("persist");
        assertThat(tools.persisted).isEmpty();

        // 补意见后再次提交：驳回成功且零落库
        WorkflowView rejected = decideWith(service, "wf-blank", ApprovalDecision.REJECT, "信息不足", "trace-3");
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
                newCmd("wf-exist", null, null, null, "trace-1"),
                new ApprovalWorkflowService.ReviewTarget("8", "REQ-20261223-0001"));

        assertThat(submitted.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(submitted.reviewMode()).isEqualTo(RequirementWorkflowState.MODE_EXISTING);
        assertThat(submitted.targetReqCode()).isEqualTo("REQ-20261223-0001");
        assertThat(submitted.analysis()).contains("REVIEWING");
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.persisted).isEmpty();

        // 8.1：既有评审驳回也必须带意见
        WorkflowView blank = decideWith(service, "wf-exist", ApprovalDecision.REJECT, "", "trace-2");
        assertThat(blank.failure()).contains("驳回原因");
        assertThat(tools.calls).containsExactly("precheck");

        // 带意见驳回：走 transition，不落需求
        WorkflowView rejected = decideWith(service, "wf-exist", ApprovalDecision.REJECT, "范围不清晰", "trace-3");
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
        service.submit(newCmd("wf-exist-ok", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("9", "REQ-20261223-0002"));

        WorkflowView approved = decideWith(service, "wf-exist-ok", ApprovalDecision.APPROVE, "", "trace-2");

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
            assertThat(command.reqCode()).isEqualTo("REQ-20261223-0001");
            assertThat(command.description()).contains("REVIEWING");
            return new RequirementAnalysis(
                    "COMPLETED", "既有需求范围与验收口径需确认", List.of("验收口径缺失"),
                    List.of("补充验收标准"), "a2a-analyze-wf-exist-delegate");
        };
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), delegator);

        WorkflowView submitted = service.submit(
                newCmd(
                        "wf-exist-delegate", null, null, null, "t", "user-1"),
                new ApprovalWorkflowService.ReviewTarget("8", "REQ-20261223-0001"));

        assertThat(submitted.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(submitted.analysis()).contains("### 分析摘要").contains("### 风险点")
                .contains("### 建议").contains("### 评审对象")
                .contains("验收口径缺失").contains("补充验收标准");
        assertThat(submitted.approvalOpinion()).contains("既有需求范围与验收口径需确认");
        assertThat(calls[0]).isEqualTo(1);
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.persisted).isEmpty();
    }

    @Test
    @DisplayName("低置信度分析：不生成同意立项意见，改给证据不足提示且结论以 Markdown 整理")
    void lowConfidenceAnalysisDoesNotSuggestApproval() throws Exception {
        RecordingTools tools = new RecordingTools();
        RequirementAnalysisDelegator delegator = command -> new RequirementAnalysis(
                "COMPLETED",
                "置信度低；本次需求查询结果为 0 条，且仅有标题和描述，无法校验实际状态与版本",
                List.of("无法校验实际状态", "版本 2 无变更内容"),
                List.of("核对需求编号后重新只读查询"),
                "a2a-analyze-wf-low-confidence");

        WorkflowView view = delegatedService(tools, MemorySaver.builder().build(), delegator)
                .submit(newCmd("wf-low-confidence", null, null, null, "t", "user-1"),
                        new ApprovalWorkflowService.ReviewTarget("8", "REQ-20261229-0002"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(view.approvalOpinion())
                .contains("信息不足，暂不形成审批结论")
                .contains("不建议直接批准")
                .contains("置信度低")
                .doesNotContain("同意立项");
        assertThat(view.analysis()).contains("### 分析摘要").contains("### 风险点")
                .contains("### 建议").contains("### 评审对象")
                .contains("- 无法校验实际状态");
        assertThat(tools.transitions).isEmpty();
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
                newCmd("wf-exist-fail", null, null, null, "t"),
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
                newCmd("wf-exist-st", null, null, null, "t"),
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
        service.submit(newCmd("wf-ver", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("11", "REQ-20261223-0004"));

        WorkflowView approved = decideWith(service, "wf-ver", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(approved.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.lastTransitionCommand().expectedVersion()).isEqualTo(7);
        assertThat(tools.calls).containsExactly("precheck", "transition");
    }

    @Test
    @DisplayName("旧流程字段不变：新建模式视图不出现既有评审标识")
    void newFlowKeepsLegacyFields() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(newCmd(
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

        WorkflowView view = service.submit(newCmd(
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
        service.submit(newCmd(
                "wf-reviewer", "标题", "描述", "P1", "trace", "reporter-1", "reviewer-1"));

        WorkflowView view = decideWith(service, "wf-reviewer", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.lastPersistCommand().reviewer()).isEqualTo("reviewer-1");
        assertThat(tools.lastPersistCommand().userId()).isEqualTo("reporter-1");
    }

    @Test
    @DisplayName("批准：落库使用生成的审批意见")
    void approvePersistsWithGeneratedOpinion() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(newCmd(
                "wf-approve", "标题", "描述", "P1", "trace"));

        WorkflowView view = decideWith(service, "wf-approve", ApprovalDecision.APPROVE, "", "trace-2");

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
        service.submit(newCmd(
                "wf-modify", "标题", "描述", "P1", "trace"));

        WorkflowView view = decideWith(service, "wf-modify", ApprovalDecision.MODIFY,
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
        service.submit(newCmd(
                "wf-reject", "标题", "描述", "P1", "trace"));

        WorkflowView view = decideWith(service, "wf-reject", ApprovalDecision.REJECT, "信息不足", "trace-2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_REJECTED);
        assertThat(view.requirementId()).isEmpty();
        assertThat(tools.calls).containsExactly("analyze");
    }

    @Test
    @DisplayName("重复恢复幂等：同一流程再次提交决策只产生一条需求")
    void repeatedDecisionIsIdempotent() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(newCmd(
                "wf-idem", "标题", "描述", "P1", "trace"));

        WorkflowView first = decideWith(service, "wf-idem", ApprovalDecision.APPROVE, "", "trace-2");
        WorkflowView second = decideWith(service, "wf-idem", ApprovalDecision.APPROVE, "", "trace-3");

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

        WorkflowView view = service.submit(newCmd(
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

        WorkflowView view = service.submit(newCmd(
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
        service.submit(newCmd("wf-exist-reject-1", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("263", "REQ-20261227-0066"));

        WorkflowView view = decideWith(service, "wf-exist-reject-1", ApprovalDecision.APPROVE, "", "t2");

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).contains("需求流转未成功").contains("仅审批人可执行");

        RecordingTools leaky = new RecordingTools();
        leaky.transitionFailure = new IllegalStateException("db://internal-host:5432 unreachable");
        ApprovalWorkflowService other = memoryService(leaky);
        other.submit(newCmd("wf-exist-reject-2", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("263", "REQ-20261227-0066"));

        WorkflowView hidden = decideWith(other, "wf-exist-reject-2", ApprovalDecision.APPROVE, "", "t2");

        assertThat(hidden.failure()).contains("请稍后重试").doesNotContain("internal-host");
    }

    @Test
    @DisplayName("落库收到1013：提示授权未就绪、保留快照且零写入，修复后同幂等键恢复")
    void persistAuthFailureRetainsSnapshotAndRecoversWithSameIdempotencyKey() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.writeFailure = new RdmpRequirementWorkflowTools.RdmpBusinessException(
                1013, "请先登录", "tr-auth-1013");
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(newCmd("wf-auth-1013", "标题", "描述", "P1", "trace-1"));

        WorkflowView failed = decideWith(service, "wf-auth-1013", ApprovalDecision.APPROVE, "", "trace-2");

        assertThat(failed.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(failed.failure())
                .contains("需求平台访问授权未就绪", "服务凭证缺失或不一致", "未写入任何需求", "追踪号：tr-auth-1013")
                .doesNotContain("需求不存在", "暂不可用", "请稍后重试");
        assertThat(tools.persisted).isEmpty();
        assertThat(tools.transitions).isEmpty();
        assertThat(tools.lastPersistCommand().workflowId()).isEqualTo("wf-auth-1013");
        // 快照仍可读，已生成的审批意见与分析结果未丢失
        WorkflowView snapshot = service.view("wf-auth-1013");
        assertThat(snapshot.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(snapshot.approvalOpinion()).isNotBlank();
        assertThat(snapshot.analysis()).isNotBlank();

        // 修复凭证后按同一 workflowId 重试：恢复落库且复用原流程幂等键
        tools.writeFailure = null;
        service.submit(newCmd("wf-auth-1013", "标题", "描述", "P1", "trace-3"));
        WorkflowView recovered = decideWith(service, "wf-auth-1013", ApprovalDecision.APPROVE, "", "trace-4");

        assertThat(recovered.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.persisted).hasSize(1).containsKey("wf-auth-1013");
        assertThat(tools.lastPersistCommand().workflowId()).isEqualTo("wf-auth-1013");
    }

    @Test
    @DisplayName("既有评审预检收到1013：进入授权未就绪失败态，不误报未找到")
    void reviewPrecheckAuthFailureIsDistinctFromNotFound() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.precheckFailure = new RdmpRequirementWorkflowTools.RdmpBusinessException(
                1013, "请先登录", "tr-pre-1013");
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(
                newCmd("wf-pre-auth", null, null, null, "trace-1"),
                new ApprovalWorkflowService.ReviewTarget("263", "REQ-20261227-0066"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure())
                .contains("访问授权未就绪", "未写入任何需求", "追踪号：tr-pre-1013")
                .doesNotContain("没有找到", "暂不可用");
        assertThat(tools.transitions).isEmpty();
    }

    @Test
    @DisplayName("落库失败时诚实降级：状态 FAILED 且不泄露异常类名")
    void writeFailureDegradesHonestly() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.writeFailure = new IllegalStateException("db://internal-host:5432 unreachable");
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(newCmd(
                "wf-fail-write", "标题", "描述", "P1", "trace"));

        WorkflowView view = decideWith(service, "wf-fail-write", ApprovalDecision.APPROVE, "", "trace-2");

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
        before.submit(newCmd(
                "wf-restart", "标题", "描述", "P1", "trace"));

        // 模拟服务重启：新建 saver 与 service，但沿用同一检查点目录
        RecordingTools secondTools = new RecordingTools();
        ApprovalWorkflowService after = service(secondTools, FileSystemSaver.builder()
                .targetFolder(folder).build());

        WorkflowView view = decideWith(after, "wf-restart", ApprovalDecision.APPROVE, "", "trace-2");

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

    /** 新建提交：默认带上提出人与审批人，审批人用于决策身份校验。 */
    private static ApprovalWorkflowService.SubmitCommand newCmd(String workflowId, String title,
                                                                 String description, String priority,
                                                                 String traceId) {
        return new ApprovalWorkflowService.SubmitCommand(workflowId, title, description, priority,
                traceId, "reporter-1", "reviewer-1");
    }

    private static ApprovalWorkflowService.SubmitCommand newCmd(String workflowId, String title,
                                                                 String description, String priority,
                                                                 String traceId, String userId) {
        return new ApprovalWorkflowService.SubmitCommand(workflowId, title, description, priority,
                traceId, userId, "reviewer-1");
    }

    private static ApprovalWorkflowService.SubmitCommand newCmd(String workflowId, String title,
                                                                 String description, String priority,
                                                                 String traceId, String userId,
                                                                 String reviewer) {
        return new ApprovalWorkflowService.SubmitCommand(workflowId, title, description, priority,
                traceId, userId, reviewer);
    }

    /** 以流程登记审批人身份提交决策。 */
    private static WorkflowView decideWith(ApprovalWorkflowService service, String workflowId,
                                           ApprovalDecision decision, String opinion, String traceId) {
        return service.decide(workflowId, decision, opinion, traceId, "reviewer-1");
    }

    private ApprovalWorkflowService delegatedService(
            RequirementWorkflowTools tools,
            BaseCheckpointSaver saver,
            RequirementAnalysisDelegator delegator) throws GraphStateException {
        return new ApprovalWorkflowService(
                new RequirementApprovalGraph(tools, saver, NodeToolPermissions.defaults(), delegator),
                Duration.ofSeconds(30));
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
            return new RequirementAnalysis(
                    "COMPLETED", "渠道酬金对账建议补充对账周期", List.of("口径不齐"),
                    List.of("明确字段"), "a2a-analyze-wf-delegate");
        };
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), delegator);

        WorkflowView submitted = service.submit(newCmd(
                "wf-delegate", "标题", "描述", "P1", "trace-1", "user-1"));
        assertThat(submitted.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(submitted.analysis()).contains("渠道酬金对账建议补充对账周期")
                .contains("口径不齐").contains("明确字段")
                // 本地历史需求作为只读补充拼在委托结论之后
                .contains("参考历史需求：历史需求A");
        assertThat(submitted.approvalOpinion()).contains("渠道酬金对账建议补充对账周期");
        assertThat(tools.calls).containsExactly("analyze");
        assertThat(calls[0]).isEqualTo(1);

        WorkflowView persisted = decideWith(service, "wf-delegate", ApprovalDecision.APPROVE, "", "trace-2");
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
        ApprovalWorkflowService service = new ApprovalWorkflowService(graph, Duration.ofSeconds(30));

        WorkflowView view = service.submit(newCmd(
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
    @DisplayName("委托超时：失败文案原样透传并保留任务标识，不推进审批")
    void delegationTimeoutMessagePassthrough() throws Exception {
        RecordingTools tools = new RecordingTools();
        RequirementAnalysisDelegator delegator = command -> {
            throw new A2aDelegationException("需求分析超时，任务已保留，可重试取回",
                    "a2a-analyze-wf-timeout");
        };
        RequirementApprovalGraph graph = new RequirementApprovalGraph(
                tools, MemorySaver.builder().build(), NodeToolPermissions.defaults(), delegator);
        ApprovalWorkflowService service = new ApprovalWorkflowService(graph, Duration.ofSeconds(30));

        WorkflowView view = service.submit(newCmd(
                "wf-timeout", "标题", "描述", "P1", "trace-1"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).isEqualTo("需求分析超时，任务已保留，可重试取回");
        assertThat(view.approvalOpinion()).isEmpty();
        assertThat(tools.persisted).isEmpty();
        GraphViewQuery query = new GraphViewQuery(graph);
        assertThat(query.trace("wf-timeout"))
                .anySatisfy(step -> assertThat(step.state())
                        .containsEntry(RequirementWorkflowState.DELEGATED_TASK_ID, "a2a-analyze-wf-timeout")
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
            return new RequirementAnalysis(
                    "COMPLETED", "重试后分析完成", List.of(), List.of(), "a2a-analyze-wf-recover");
        };
        ApprovalWorkflowService service = delegatedService(
                tools, MemorySaver.builder().build(), delegator);

        WorkflowView failed = service.submit(newCmd(
                "wf-recover", "标题", "描述", "P1", "trace-1"));
        assertThat(failed.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);

        WorkflowView recovered = service.submit(newCmd(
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

        WorkflowView view = service.submit(newCmd(
                "wf-local", "标题", "描述", "P1", "trace-1"));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(view.analysis()).contains("历史需求A");
        assertThat(tools.calls).contains("analyze");
    }

    @Test
    @DisplayName("既有评审携带过期版本：预检拒绝流转并提示已被他人修改")
    void existingReviewWithStaleVersionIsRejected() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.precheckVersion = 5;
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView stale = service.submit(
                new ApprovalWorkflowService.SubmitCommand("wf-stale", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("13", "REQ-20261227-0005", 4));

        assertThat(stale.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(stale.failure()).contains("已被他人修改").contains("5");
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.transitions).isEmpty();

        // 携带最新版本可正常进入中断点
        WorkflowView fresh = service.submit(
                new ApprovalWorkflowService.SubmitCommand("wf-fresh", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("13", "REQ-20261227-0005", 5));
        assertThat(fresh.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
    }

    @Test
    @DisplayName("既有评审遇到工具不可用：原因原样回传界面，不流转不落库")
    void existingReviewReportsToolUnavailableReason() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.precheckFailure = new WorkflowToolUnavailableException(
                "当前服务使用进程内演示工具（agent.workflow-tools.mode=local），无法执行既有需求评审");
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(
                new ApprovalWorkflowService.SubmitCommand("wf-local-mode", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("282", "REQ-20261227-0085", 2));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        // 不能被「需求状态核对暂不可用」的兜底文案盖掉，否则界面看不到真实原因
        assertThat(view.failure()).contains("mode=local").doesNotContain("暂不可用");
        assertThat(tools.calls).containsExactly("precheck");
        assertThat(tools.transitions).isEmpty();
        assertThat(tools.persisted).isEmpty();
    }

    @Test
    @DisplayName("既有评审预检抛其他异常：仍按兜底文案提示，不泄露堆栈")
    void existingReviewKeepsFallbackMessageOnUnexpectedError() throws Exception {
        RecordingTools tools = new RecordingTools();
        tools.precheckFailure = new IllegalStateException("connection reset");
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(
                new ApprovalWorkflowService.SubmitCommand("wf-precheck-err", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("13", "REQ-20261227-0005", 1));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_FAILED);
        assertThat(view.failure()).isEqualTo("需求状态核对暂不可用，请稍后重试");
        assertThat(tools.transitions).isEmpty();
    }

    @Test
    @DisplayName("新建未指定审批人：拒绝提交、不建检查点、不进入中断点")
    void newSubmitWithoutReviewerIsRejectedBeforeCheckpoint() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);

        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                "wf-no-reviewer", "标题", "描述", "P1", "trace", "reporter-1", "  "));

        assertThat(view.status()).isEqualTo(RequirementWorkflowState.STATUS_NEEDS_INPUT);
        assertThat(view.missingFields()).containsExactly("需求审批人");
        assertThat(view.failure()).contains("审批人");
        // 未创建检查点：按同一标识查不到任何流程
        assertThat(service.view("wf-no-reviewer").status()).isEmpty();
        assertThat(tools.calls).isEmpty();
    }

    @Test
    @DisplayName("审批人随快照持久化：服务重启后仍可按登记的审批人恢复")
    void reviewerSurvivesCheckpointRestart(@TempDir Path folder) throws Exception {
        ApprovalWorkflowService before = service(new RecordingTools(), FileSystemSaver.builder()
                .targetFolder(folder).build());
        before.submit(newCmd("wf-reviewer-restart", "标题", "描述", "P1", "trace"));

        RecordingTools afterTools = new RecordingTools();
        ApprovalWorkflowService after = service(afterTools, FileSystemSaver.builder()
                .targetFolder(folder).build());

        // 换身份决策被拒，说明审批人确实随快照读回
        WorkflowView rejected = after.decide("wf-reviewer-restart", ApprovalDecision.APPROVE, "",
                "trace-2", "someone-else");
        assertThat(rejected.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(rejected.failure()).contains("reviewer-1");
        assertThat(afterTools.persisted).isEmpty();

        WorkflowView approved = after.decide("wf-reviewer-restart", ApprovalDecision.APPROVE, "",
                "trace-3", "reviewer-1");
        assertThat(approved.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(afterTools.persisted).hasSize(1);
    }

    @Test
    @DisplayName("非指定审批人提交批准：拒绝、停在中断点、零写入")
    void decisionByOtherIdentityIsRejected() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(newCmd("wf-identity", "标题", "描述", "P1", "trace"));

        WorkflowView rejected = service.decide("wf-identity", ApprovalDecision.APPROVE, "",
                "trace-2", "intruder-1");

        assertThat(rejected.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(rejected.failure()).contains("reviewer-1").contains("审批人");
        assertThat(rejected.requirementId()).isEmpty();
        assertThat(tools.persisted).isEmpty();
        assertThat(tools.calls).containsExactly("analyze");

        // 快照保持不变：随后由登记的审批人仍可恢复
        WorkflowView approved = decideWith(service, "wf-identity", ApprovalDecision.APPROVE, "", "trace-3");
        assertThat(approved.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.persisted).hasSize(1);
    }

    @Test
    @DisplayName("决策缺少身份：拒绝且不恢复流程")
    void decisionWithoutIdentityIsRejected() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(newCmd("wf-no-identity", "标题", "描述", "P1", "trace"));

        WorkflowView rejected = service.decide("wf-no-identity", ApprovalDecision.APPROVE,
                "", "trace-2", null);

        assertThat(rejected.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(rejected.failure()).contains("缺少审批人身份");
        assertThat(tools.persisted).isEmpty();
    }

    @Test
    @DisplayName("既有需求评审不登记审批人：只要求身份存在，审批人由数据面判定")
    void existingReviewRequiresIdentityOnly() throws Exception {
        RecordingTools tools = new RecordingTools();
        ApprovalWorkflowService service = memoryService(tools);
        service.submit(new ApprovalWorkflowService.SubmitCommand("wf-exist-id", null, null, null, "t"),
                new ApprovalWorkflowService.ReviewTarget("12", "REQ-20261227-0001"));

        // 身份缺失：拒绝且不流转
        WorkflowView noIdentity = service.decide("wf-exist-id", ApprovalDecision.APPROVE, "", "t2", "");
        assertThat(noIdentity.status()).isEqualTo(RequirementWorkflowState.STATUS_AWAITING_APPROVAL);
        assertThat(noIdentity.failure()).contains("缺少审批人身份");
        assertThat(tools.transitions).isEmpty();

        // 身份存在但与提交人不同：工作流不重复比对，交给数据面流转规则
        WorkflowView approved = service.decide("wf-exist-id", ApprovalDecision.APPROVE, "",
                "t3", "any-reviewer");
        assertThat(approved.status()).isEqualTo(RequirementWorkflowState.STATUS_PERSISTED);
        assertThat(tools.transitions).hasSize(1);
    }
}
