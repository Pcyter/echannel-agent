package com.nxch.agent.graph.workflow;

import com.alibaba.cloud.ai.graph.NodeOutput;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.InterruptionMetadata;
import com.alibaba.cloud.ai.graph.state.StateSnapshot;
import com.nxch.agent.graph.dto.WorkflowDtos.WorkflowView;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.nxch.agent.graph.workflow.RequirementWorkflowState.ANALYSIS;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.APPROVAL_OPINION;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.DECIDED_OPINION;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.DESCRIPTION;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.FAILURE;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.MISSING_FIELDS;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.PRIORITY;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.REQUIREMENT_ID;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS_AWAITING_APPROVAL;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.TITLE;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.TRACE_ID;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.WORKFLOW_ID;

/**
 * 需求审批工作流的对外编排：提交、查看待办、提交人工决策并从中断点恢复。
 *
 * <p>幂等口径：流程实例标识即 checkpoint 的 threadId 与落库幂等键。已落库或已驳回的流程再次收到
 * 决策时直接返回既有结果，不会重复写入需求。</p>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ApprovalWorkflowService {

    /** 生产默认超时：3 分钟。 */
    private static final Duration DEFAULT_RUN_TIMEOUT = Duration.ofMinutes(3);

    private final RequirementApprovalGraph graph;
    private final Duration runTimeout;

    /** 容器注入构造器：超时取生产默认值。 */
    @Autowired
    public ApprovalWorkflowService(RequirementApprovalGraph graph) {
        this(graph, DEFAULT_RUN_TIMEOUT);
    }

    /** 提交一条需求（新建模式）并推进到人工中断点或流程终点。 */
    public WorkflowView submit(SubmitCommand command) {
        return submit(command, null);
    }

    /** 提交既有需求评审（EXISTING 模式）：reqCode/id 入口 → 预检 → 意见 → 中断 → 流转。 */
    public WorkflowView submit(SubmitCommand command, ReviewTarget target) {
        String workflowId = command.workflowId() == null || command.workflowId().isBlank()
                ? "wf-" + UUID.randomUUID()
                : command.workflowId();
        // 新建必须登记审批人：空审批人直接拒绝，不创建检查点、不进入中断点（design D4）。
        // 既有需求评审不登记审批人，由数据面按既有规则判定（design D5）。
        if (target == null && (command.reviewer() == null || command.reviewer().isBlank())) {
            log.info("workflow.submit.reject.no-reviewer traceId={} workflowId={}",
                    command.traceId(), workflowId);
            return new WorkflowView(workflowId, RequirementWorkflowState.STATUS_NEEDS_INPUT,
                    List.of("需求审批人"), "", "", "",
                    "新建需求必须指定审批人，请补充审批人后重新提交；本次未创建流程检查点",
                    nullToEmpty(command.traceId()));
        }
        RunnableConfig config = RunnableConfig.builder().threadId(workflowId).build();
        Map<String, Object> input = new LinkedHashMap<>();
        input.put(WORKFLOW_ID, workflowId);
        input.put(TRACE_ID, nullToEmpty(command.traceId()));
        input.put(RequirementWorkflowState.USER_ID, nullToEmpty(command.userId()));
        if (target != null) {
            input.put(RequirementWorkflowState.REVIEW_MODE, RequirementWorkflowState.MODE_EXISTING);
            input.put(RequirementWorkflowState.TARGET_REQUIREMENT_ID,
                    target.requirementId() == null ? "" : target.requirementId());
            input.put(RequirementWorkflowState.TARGET_REQ_CODE,
                    target.reqCode() == null ? "" : target.reqCode());
            if (target.version() != null && target.version() > 0) {
                // 携带版本用于预检比对：界面停留期间被他人修改时拒绝流转
                input.put(RequirementWorkflowState.EXPECTED_VERSION, String.valueOf(target.version()));
            }
        } else {
            input.put(TITLE, nullToEmpty(command.title()));
            input.put(DESCRIPTION, nullToEmpty(command.description()));
            input.put(PRIORITY, nullToEmpty(command.priority()));
            input.put(RequirementWorkflowState.REVIEWER, nullToEmpty(command.reviewer()));
        }

        NodeOutput last = graph.compiled().stream(input, config).blockLast(runTimeout);
        if (last instanceof InterruptionMetadata interruption) {
            // 人工中断点：审批意见已生成，尚未落库/流转
            return view(workflowId, interruption.state(), STATUS_AWAITING_APPROVAL);
        }
        if (last == null) {
            return view(workflowId, snapshotState(config), "");
        }
        return view(workflowId, last.state(), "");
    }

    /** 查看流程当前状态；未知流程返回空视图而不报错。 */
    public WorkflowView view(String workflowId) {
        RunnableConfig config = RunnableConfig.builder().threadId(workflowId).build();
        return view(workflowId, snapshotState(config), "");
    }

    /**
     * 提交人工决策并从中断点恢复。
     *
     * <p>已完成（落库或驳回）的流程直接返回既有结果，重复决策不会产生第二次写入。</p>
     *
     * <p>身份校验（design D3）：决策必须携带调用方身份；新建流程与快照登记的审批人比对，
     * 缺失或不一致一律拒绝且不恢复流程、不产生写入。既有需求评审的审批人由数据面流转规则判定，
     * 这里只要求身份存在，不重复比对（design D5）。</p>
     */
    public WorkflowView decide(String workflowId, ApprovalDecision decision, String opinion,
                               String traceId, String userId) {
        RunnableConfig config = RunnableConfig.builder().threadId(workflowId).build();
        if (!hasPendingStep(config)) {
            // 已完成（落库或驳回）或已终止的流程：按既有结果返回，重复决策不产生第二次写入
            log.info("流程无待执行中断，按既有结果返回 workflowId={}", workflowId);
            return view(workflowId, snapshotState(config), "");
        }
        OverAllState current = snapshotState(config);
        String mode = current == null ? "" : text(current, RequirementWorkflowState.REVIEW_MODE);
        boolean existingReview = RequirementWorkflowState.MODE_EXISTING.equals(mode);
        WorkflowView identityRejected = rejectIfIdentityMismatch(workflowId, current, existingReview, userId);
        if (identityRejected != null) {
            return identityRejected;
        }
        // 8.1：驳回必须填写意见；空意见直接返回可读提示且不推进状态，流程仍停在中断点可再次提交
        if (decision == ApprovalDecision.REJECT && (opinion == null || opinion.isBlank())) {
            String hint = existingReview
                    ? "驳回既有需求必须填写驳回原因，请补充评审意见后再次提交；流程仍停在评审中断点。"
                    : "驳回需求必须填写驳回原因，请补充意见后再次提交；流程仍停在审批中断点。";
            log.info("驳回意见为空，拒绝推进 workflowId={}", workflowId);
            return view(workflowId, current, STATUS_AWAITING_APPROVAL).withFailure(hint);
        }
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(RequirementWorkflowState.DECISION, decision.name());
        update.put(DECIDED_OPINION, opinion == null ? "" : opinion);
        if (traceId != null && !traceId.isBlank()) {
            update.put(TRACE_ID, traceId);
        }
        try {
            RunnableConfig updated = graph.compiled().updateState(config, update);
            OverAllState result = graph.compiled().invoke(Map.of(), updated.withResume()).orElse(null);
            return view(workflowId, result, "");
        } catch (Exception e) {
            log.warn("流程恢复失败 workflowId={} traceId={}", workflowId, traceId, e);
            WorkflowView failed = view(workflowId, snapshotState(config), "");
            return failed.withFailure("流程恢复未成功，请稍后重试");
        }
    }

    /**
     * 决策身份校验：缺失或不一致时返回拒绝视图（流程仍停在中断点），通过校验返回 {@code null}。
     *
     * <p>只读快照做比对，不推进流程、不写检查点；提示里出现的审批人来自本流程自己的快照，
     * 不涉及其他流程的数据。</p>
     */
    private WorkflowView rejectIfIdentityMismatch(String workflowId, OverAllState current,
                                                  boolean existingReview, String userId) {
        WorkflowView base = view(workflowId, current, STATUS_AWAITING_APPROVAL);
        if (userId == null || userId.isBlank()) {
            log.info("workflow.decide.reject.no-identity workflowId={}", workflowId);
            return base.withFailure("决策请求缺少审批人身份，请携带调用方身份后重试；流程仍停在中断点，未产生写入");
        }
        if (existingReview) {
            // 既有需求评审：审批人由数据面流转规则判定，这里只要求身份存在
            return null;
        }
        String reviewer = current == null ? "" : text(current, RequirementWorkflowState.REVIEWER);
        if (reviewer.isBlank()) {
            log.info("workflow.decide.reject.no-reviewer workflowId={}", workflowId);
            return base.withFailure("本流程未登记审批人，无法校验决策身份；请重新提交并指定审批人；流程仍停在中断点，未产生写入");
        }
        if (!reviewer.equals(userId.trim())) {
            log.info("workflow.decide.reject.identity-mismatch workflowId={}", workflowId);
            return base.withFailure("本流程的审批人是「" + reviewer + "」，当前身份不是该流程的审批人，不能代为决策；"
                    + "流程仍停在中断点，未产生写入");
        }
        return null;
    }

    /** 读取流程的检查点快照；流程不存在时返回空状态而不是抛错。 */
    private OverAllState snapshotState(RunnableConfig config) {
        try {
            StateSnapshot snapshot = graph.compiled().stateOf(config).orElse(null);
            return snapshot == null ? null : snapshot.state();
        } catch (RuntimeException e) {
            log.warn("读取流程快照失败，按空状态处理", e);
            return null;
        }
    }

    /**
     * 判断流程是否停在人工中断点、等待恢复。
     *
     * <p>{@code interruptBefore} 属于编译期中断：检查点快照的 {@code next} 指向待执行节点即为中断态。
     * 这里不依赖 {@code getPendingInterruption}，该接口只覆盖运行期动态中断。</p>
     */
    private boolean hasPendingStep(RunnableConfig config) {
        try {
            StateSnapshot snapshot = graph.compiled().stateOf(config).orElse(null);
            if (snapshot == null) {
                return false;
            }
            String next = snapshot.next();
            return next != null && !next.isBlank()
                    && !StateGraph.END.equals(next)
                    && !StateGraph.START.equals(next);
        } catch (RuntimeException e) {
            log.warn("读取流程中断状态失败，按无待执行步骤处理", e);
            return false;
        }
    }

    private WorkflowView view(String workflowId, OverAllState state, String fallbackStatus) {
        String status = state == null ? "" : text(state, STATUS);
        if (status.isBlank()) {
            status = fallbackStatus;
        }
        return new WorkflowView(
                workflowId,
                status,
                state == null ? List.of() : list(state, MISSING_FIELDS),
                state == null ? "" : text(state, ANALYSIS),
                state == null ? "" : text(state, APPROVAL_OPINION),
                state == null ? "" : text(state, REQUIREMENT_ID),
                state == null ? "" : text(state, FAILURE),
                state == null ? "" : text(state, TRACE_ID),
                state == null ? "" : text(state, RequirementWorkflowState.REVIEW_MODE),
                state == null ? "" : text(state, RequirementWorkflowState.TARGET_REQUIREMENT_ID),
                state == null ? "" : text(state, RequirementWorkflowState.TARGET_REQ_CODE));
    }

    private static String text(OverAllState state, String key) {
        return state.value(key).map(String::valueOf).orElse("");
    }

    private static List<String> list(OverAllState state, String key) {
        return state.value(key)
                .filter(List.class::isInstance)
                .map(value -> (List<?>) value)
                .map(items -> items.stream().map(String::valueOf).toList())
                .orElse(List.of());
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * 提交入参。{@code reviewer} 为需求平台审批人：新建模式必填（空则拒绝提交，见 design D4），
     * 既有需求评审模式不登记。
     */
    public record SubmitCommand(
            String workflowId,
            String title,
            String description,
            String priority,
            String traceId,
            String userId,
            String reviewer) {

        /** 兼容既有五参调用：缺省身份由调用方在入口层透传。 */
        public SubmitCommand(String workflowId, String title, String description,
                             String priority, String traceId) {
            this(workflowId, title, description, priority, traceId, "", "");
        }

        /** 兼容携带身份但不带审批人的六参调用。 */
        public SubmitCommand(String workflowId, String title, String description,
                             String priority, String traceId, String userId) {
            this(workflowId, title, description, priority, traceId, userId, "");
        }
    }

    /** 既有需求评审入口：数字标识与编码至少一个；{@code version} 为界面携带的版本，可空。 */
    public record ReviewTarget(String requirementId, String reqCode, Integer version) {

        /** 兼容不携带版本的调用：不参与版本比对。 */
        public ReviewTarget(String requirementId, String reqCode) {
            this(requirementId, reqCode, null);
        }
    }
}
