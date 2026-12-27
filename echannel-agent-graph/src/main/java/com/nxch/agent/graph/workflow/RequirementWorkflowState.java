package com.nxch.agent.graph.workflow;

/**
 * 需求审批工作流的共享状态键与状态值。
 *
 * <p>键名同时用于 {@code KeyStrategy} 注册与 checkpoint 序列化：只存可恢复的流程状态，
 * 不存原始提示词、模型原文或工具入参敏感值。</p>
 */
public final class RequirementWorkflowState {

    /** 流程实例标识，同时作为 checkpoint 的 threadId 与落库幂等键。 */
    public static final String WORKFLOW_ID = "workflowId";
    public static final String TITLE = "title";
    public static final String DESCRIPTION = "description";
    public static final String PRIORITY = "priority";
    /** 缺失的必填字段（中文名）。 */
    public static final String MISSING_FIELDS = "missingFields";
    /** 需求分析结论。 */
    public static final String ANALYSIS = "analysis";
    /** 面向用户的需求分析中文摘要（来自远端委托或本地补充）。 */
    public static final String ANALYSIS_SUMMARY = "analysisSummary";
    /** 委托问答服务执行需求分析的 A2A 任务标识，用于幂等与排查。 */
    public static final String DELEGATED_TASK_ID = "delegatedTaskId";
    /** 调用方用户标识，委托 A2A 时透传。 */
    public static final String USER_ID = "userId";
    /**
     * 需求平台审批人：新建提交时必填，并作为决策身份校验依据；既有需求评审不登记（由数据面判定审批人）。
     */
    public static final String REVIEWER = "reviewer";
    /** 生成的审批意见。 */
    public static final String APPROVAL_OPINION = "approvalOpinion";
    /** 人工决策：APPROVE / MODIFY / REJECT。 */
    public static final String DECISION = "decision";
    /** 人工修改后的审批意见（MODIFY 时生效）。 */
    public static final String DECIDED_OPINION = "decidedOpinion";
    /** 落库后返回的需求标识。 */
    public static final String REQUIREMENT_ID = "requirementId";
    /** 评审入口指定的既有需求数字标识/编码；与新建流程区分。 */
    public static final String TARGET_REQUIREMENT_ID = "targetRequirementId";
    public static final String TARGET_REQ_CODE = "targetReqCode";
    /** 入口模式：NEW（新建立项）/ EXISTING（既有需求评审）。 */
    public static final String REVIEW_MODE = "reviewMode";
    public static final String MODE_NEW = "NEW";
    public static final String MODE_EXISTING = "EXISTING";
    /** 预检取到的当前状态与版本，供流转做乐观锁。 */
    public static final String TARGET_STATUS = "targetStatus";
    public static final String TARGET_VERSION = "targetVersion";
    /** 调用方提交评审时携带的版本；预检发现已变化时拒绝流转，避免覆盖他人修改。 */
    public static final String EXPECTED_VERSION = "expectedVersion";
    public static final String TRACE_ID = "traceId";
    /** 流程当前状态，取值见下方 STATUS_* 常量。 */
    public static final String STATUS = "status";
    /** 可读的失败原因（不含异常类名与内部标识）。 */
    public static final String FAILURE = "failure";

    public static final String STATUS_SUBMITTED = "SUBMITTED";
    public static final String STATUS_NEEDS_INPUT = "NEEDS_INPUT";
    public static final String STATUS_ANALYZED = "ANALYZED";
    public static final String STATUS_AWAITING_APPROVAL = "AWAITING_APPROVAL";
    public static final String STATUS_PERSISTED = "PERSISTED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_FAILED = "FAILED";

    private RequirementWorkflowState() {
    }
}
