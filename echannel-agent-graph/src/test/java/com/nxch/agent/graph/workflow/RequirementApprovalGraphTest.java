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
        RuntimeException readFailure;
        RuntimeException writeFailure;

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
            if (writeFailure != null) {
                throw writeFailure;
            }
            return persisted.computeIfAbsent(command.workflowId(), key ->
                    new PersistedRequirement("REQ-" + key));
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
}
