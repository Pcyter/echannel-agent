package com.nxch.agent.graph.workflow;

import java.util.List;

/**
 * 需求工作流对外部业务能力的访问端口。
 *
 * <p>工作流节点只通过本端口触达需求数据，节点不直接访问数据库；生产实现由 MCP 工具面提供，
 * 并按节点绑定工具集（分析节点只读，落库节点才具备写权限且默认拒绝未授权调用）。</p>
 */
public interface RequirementWorkflowTools {

    /**
     * 查询可参考的历史需求（只读）。
     *
     * @param title 需求标题
     * @return 命中需求的标题列表；无命中时返回空列表
     */
    List<String> findSimilarRequirements(String title);

    /**
     * 落库需求与审批意见（写）。
     *
     * <p>实现必须以 {@link PersistCommand#workflowId()} 作为幂等键：同一流程实例重复落库
     * 不得产生第二条需求记录。</p>
     */
    PersistedRequirement persistRequirement(PersistCommand command);

    /**
     * 既有需求评审预检（只读）：按数字标识或编码取当前状态与版本。
     * 未实现的适配器默认拒绝，避免被误当成新建流程处理。
     */
    default ExistingRequirement precheckExisting(PrecheckCommand command) {
        throw new IllegalStateException("当前需求工具不支持既有需求评审预检");
    }

    /**
     * 既有需求流转（写）：approve=评审通过，reject=驳回；意见必填规则由工作流保证。
     * 实现必须以 {@code workflowId} 作为幂等键，重复决策不得产生第二次流转。
     */
    default TransitionResult transitionExisting(TransitionCommand command) {
        throw new IllegalStateException("当前需求工具不支持既有需求流转");
    }

    /** 既有需求预检入参：id 与 reqCode 至少一个；userId 为发起人身份，供数据面校验审批人。 */
    record PrecheckCommand(String requirementId, String reqCode, String traceId, String userId) {

        /** 兼容不携带身份的三参调用。 */
        public PrecheckCommand(String requirementId, String reqCode, String traceId) {
            this(requirementId, reqCode, traceId, null);
        }
    }

    /** 既有需求当前快照。 */
    record ExistingRequirement(String requirementId, String reqCode, String status, int version) {
    }

    /** 流转入参。 */
    record TransitionCommand(
            String workflowId,
            String requirementId,
            String reqCode,
            String action,
            String opinion,
            int expectedVersion,
            String traceId,
            String userId) {

        /** 兼容不携带身份的七参调用。 */
        public TransitionCommand(String workflowId, String requirementId, String reqCode, String action,
                                 String opinion, int expectedVersion, String traceId) {
            this(workflowId, requirementId, reqCode, action, opinion, expectedVersion, traceId, null);
        }
    }

    /** 流转结果。 */
    record TransitionResult(String requirementId, String reqCode, String status, int version) {
    }

    /** 落库入参。{@code reviewer} 为需求平台审批人，可空。 */
    record PersistCommand(
            String workflowId,
            String title,
            String description,
            String priority,
            String analysis,
            String approvalOpinion,
            String traceId,
            String userId,
            String reviewer) {

        /** 兼容不携带身份的七参调用。 */
        public PersistCommand(String workflowId, String title, String description, String priority,
                              String analysis, String approvalOpinion, String traceId) {
            this(workflowId, title, description, priority, analysis, approvalOpinion, traceId, null, null);
        }

        /** 兼容携带身份但不带审批人的八参调用。 */
        public PersistCommand(String workflowId, String title, String description, String priority,
                              String analysis, String approvalOpinion, String traceId, String userId) {
            this(workflowId, title, description, priority, analysis, approvalOpinion, traceId, userId, null);
        }
    }

    /** 落库结果。 */
    record PersistedRequirement(String requirementId) {
    }
}
