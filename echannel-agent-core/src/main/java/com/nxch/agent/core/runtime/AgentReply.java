package com.nxch.agent.core.runtime;

import java.util.List;

/**
 * Agent 统一输出。前端必须固定渲染 evidence 与 confidence，并展示「仅供参考」提示。
 */
public record AgentReply(
        String taskId,
        String text,
        List<Evidence> evidence,
        Confidence confidence,
        List<Action> actions,
        Usage usage,
        boolean degraded,
        String degradeReason
) {

    public AgentReply {
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        actions = actions == null ? List.of() : List.copyOf(actions);
        usage = usage == null ? Usage.unavailable() : usage;
    }

    public static AgentReply degraded(String taskId, String text, String reason) {
        return new AgentReply(taskId, text, List.of(), Confidence.LOW, List.of(),
                Usage.unavailable(), true, reason);
    }
}
