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

    /** 落库入参。 */
    record PersistCommand(
            String workflowId,
            String title,
            String description,
            String priority,
            String analysis,
            String approvalOpinion,
            String traceId) {
    }

    /** 落库结果。 */
    record PersistedRequirement(String requirementId) {
    }
}
