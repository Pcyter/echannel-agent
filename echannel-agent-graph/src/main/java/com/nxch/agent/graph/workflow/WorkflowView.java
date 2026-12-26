package com.nxch.agent.graph.workflow;

import java.util.List;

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
