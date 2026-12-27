package com.nxch.agent.graph.workflow;

import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;

/**
 * 需求分析委托端口：Graph 的 analyze 节点只依赖本端口，不感知 A2A 传输与远端框架。
 *
 * <p>返回 {@code null} 表示未启用委托，节点回退本地只读实现；失败时抛出
 * {@link A2aDelegationException}，携带可读中文原因与用于排查/幂等的任务标识。</p>
 */
public interface RequirementAnalysisDelegator {

    RequirementAnalysis analyze(AnalysisCommand command);

    /** 回滚实现：不发起远端委托。 */
    static RequirementAnalysisDelegator disabled() {
        return command -> null;
    }

    /** 委托入参，含身份与追踪上下文。 */
    record AnalysisCommand(
            String workflowId,
            String title,
            String description,
            String priority,
            String traceId,
            String userId) {
    }
}
