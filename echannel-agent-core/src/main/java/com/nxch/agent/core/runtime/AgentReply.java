package com.nxch.agent.core.runtime;

import java.util.List;

/**
 * Agent 统一输出。前端必须固定渲染 evidence 与 confidence，并展示「仅供参考」提示。
 *
 * <p>{@code status}/{@code steps}/{@code clarification}/{@code memoryChanges} 是新增的可选结构：只在需要时填，
 * 旧的 8 参构造器仍可用（默认 {@link TurnStatus#COMPLETED}、空步骤、无追问、无记忆变更），
 * 所以既有调用点不改也不会丢字段（design.md D5）。</p>
 */
public record AgentReply(
        String taskId,
        String text,
        List<Evidence> evidence,
        Confidence confidence,
        List<Action> actions,
        Usage usage,
        boolean degraded,
        String degradeReason,
        TurnStatus status,
        List<String> steps,
        Clarification clarification,
        List<MemoryChange> memoryChanges
) {

    public AgentReply {
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        actions = actions == null ? List.of() : List.copyOf(actions);
        usage = usage == null ? Usage.unavailable() : usage;
        status = status == null ? TurnStatus.COMPLETED : status;
        steps = steps == null ? List.of() : List.copyOf(steps);
        memoryChanges = memoryChanges == null ? List.of() : List.copyOf(memoryChanges);
    }

    /** 兼容旧构造点：不填澄清项与记忆变更。 */
    public AgentReply(String taskId, String text, List<Evidence> evidence, Confidence confidence,
                      List<Action> actions, Usage usage, boolean degraded, String degradeReason,
                      TurnStatus status, List<String> steps, Clarification clarification) {
        this(taskId, text, evidence, confidence, actions, usage, degraded, degradeReason,
                status, steps, clarification, List.of());
    }

    /** 兼容旧构造点：不填新字段。 */
    public AgentReply(String taskId, String text, List<Evidence> evidence, Confidence confidence,
                      List<Action> actions, Usage usage, boolean degraded, String degradeReason) {
        this(taskId, text, evidence, confidence, actions, usage, degraded, degradeReason,
                degraded ? TurnStatus.DEGRADED : TurnStatus.COMPLETED, List.of(), null, List.of());
    }

    /** 返回附带本轮记忆变更的副本，不改变回答正文与其他契约字段。 */
    public AgentReply withMemoryChanges(List<MemoryChange> changes) {
        List<MemoryChange> merged = changes == null ? List.of() : List.copyOf(changes);
        if (merged.isEmpty() || !memoryChanges.isEmpty()) {
            return this;
        }
        return new AgentReply(taskId, text, evidence, confidence, actions, usage, degraded,
                degradeReason, status, steps, clarification, merged);
    }

    public AgentReply withText(String newText) {
        return new AgentReply(taskId, newText, evidence, confidence, actions, usage, degraded,
                degradeReason, status, steps, clarification, memoryChanges);
    }

    public static AgentReply degraded(String taskId, String text, String reason) {
        return new AgentReply(taskId, text, List.of(), Confidence.LOW, List.of(),
                Usage.unavailable(), true, reason, TurnStatus.DEGRADED, List.of(), null, List.of());
    }
}
