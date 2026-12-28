package com.nxch.agent.graph.dto;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * 需求审批工作流的 HTTP 交互类型（原散落在 {@code graph.workflow} 与控制器内嵌，本次归位到 dto 包）。
 *
 * <p>只放报文与视图，不放服务依赖：既有需求评审的目标装配留在控制器。</p>
 */
public final class WorkflowDtos {

    private WorkflowDtos() {
    }

    /**
     * 需求审批流程的对外视图。
     *
     * @param workflowId       流程实例标识（同时是落库幂等键）
     * @param status           流程状态：SUBMITTED / NEEDS_INPUT / ANALYZED / AWAITING_APPROVAL /
     *                         PERSISTED / REJECTED / FAILED
     * @param missingFields    仍需补充的字段（中文名）
     * @param analysis         需求分析结论
     * @param approvalOpinion  审批意见（MODIFY 后为人工修改后的意见）
     * @param requirementId    落库后的需求标识
     * @param failure          可读失败原因；为空表示未失败
     * @param traceId          链路追踪标识
     */
    public record WorkflowView(
            String workflowId,
            String status,
            List<String> missingFields,
            String analysis,
            String approvalOpinion,
            String requirementId,
            String failure,
            String traceId,
            String reviewMode,
            String targetRequirementId,
            String targetReqCode) {

        public WorkflowView {
            missingFields = missingFields == null ? List.of() : List.copyOf(missingFields);
            reviewMode = reviewMode == null || reviewMode.isBlank() ? "NEW" : reviewMode;
            targetRequirementId = targetRequirementId == null ? "" : targetRequirementId;
            targetReqCode = targetReqCode == null ? "" : targetReqCode;
        }

        /** 兼容旧调用方：不区分入口模式时使用。 */
        public WorkflowView(
                String workflowId, String status, List<String> missingFields, String analysis,
                String approvalOpinion, String requirementId, String failure, String traceId) {
            this(workflowId, status, missingFields, analysis, approvalOpinion, requirementId,
                    failure, traceId, null, null, null);
        }

        /** 复制一份并覆盖失败原因，用于恢复失败时的可读提示。 */
        public WorkflowView withFailure(String message) {
            return new WorkflowView(workflowId, status, missingFields, analysis, approvalOpinion,
                    requirementId, message, traceId, reviewMode, targetRequirementId, targetReqCode);
        }
    }

    /**
     * 提交需求入参。
     *
     * <p>{@code mode=existing} 走既有需求评审：必须以 {@code requirementId} 或 {@code reqCode} 指向已入库需求，
     * 标题、描述与审批人可空；未声明 {@code mode} 时保持新建语义，标题、描述与审批人均必填。{@code reviewer}
     * 为需求平台审批人，新建时登记进流程快照，作为后续决策的身份校验依据。</p>
     */
    public record SubmitRequest(
            String workflowId,
            String title,
            String description,
            String priority,
            String mode,
            String requirementId,
            String reqCode,
            String reviewer,
            Integer version) {

        /** 兼容既有新建模式的四参调用。 */
        public SubmitRequest(String workflowId, String title, String description, String priority) {
            this(workflowId, title, description, priority, null, null, null, null, null);
        }

        /** 兼容不携带审批人的评审模式七参调用。 */
        public SubmitRequest(String workflowId, String title, String description, String priority,
                             String mode, String requirementId, String reqCode) {
            this(workflowId, title, description, priority, mode, requirementId, reqCode, null, null);
        }

        /** 兼容不携带版本的八参调用。 */
        public SubmitRequest(String workflowId, String title, String description, String priority,
                             String mode, String requirementId, String reqCode, String reviewer) {
            this(workflowId, title, description, priority, mode, requirementId, reqCode, reviewer, null);
        }

        /** 显式 {@code mode=existing} 才切换语义，避免老报文（无 mode）被误判为评审。 */
        public boolean existingReview() {
            return "existing".equalsIgnoreCase(mode == null ? "" : mode.trim());
        }

        /** 新建模式必填校验：保持原有 400 口径；新建必须显式指定审批人（design D4）。 */
        public void requireNewRequirementFields() {
            if (isBlank(title)) {
                throw badRequest("需求标题不能为空");
            }
            if (isBlank(description)) {
                throw badRequest("需求描述不能为空");
            }
            if (isBlank(reviewer)) {
                throw badRequest("新建需求必须指定审批人");
            }
        }

        private static boolean isBlank(String value) {
            return value == null || value.isBlank();
        }

        private static ResponseStatusException badRequest(String message) {
            return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    /** 审批决策入参。 */
    public record DecisionRequest(String decision, String opinion) {
    }

    /** 结构图表示：类型名与文本内容。 */
    public record GraphDiagram(String type, String content) {
    }

    /** 轨迹一步：所处节点、下一步节点与当时的状态快照。 */
    public record GraphTraceStep(String node, String next, Map<String, Object> state) {
    }
}
