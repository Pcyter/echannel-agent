package com.nxch.agent.app.dto;

import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;

import java.util.List;

/**
 * 对话响应。前 9 个字段是既有契约，不得改名改义；后 3 个为本轮阶段的结构化补充，
 * 旧客户端忽略即可（design.md D5）。
 */
public record ChatResponse(
        String sessionId,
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
        List<MemoryChangeDto> memoryChanges
) {

    public ChatResponse {
        memoryChanges = memoryChanges == null ? List.of() : List.copyOf(memoryChanges);
    }

    /** 兼容旧构造点。 */
    public ChatResponse(String sessionId, String taskId, String text, List<Evidence> evidence,
                        Confidence confidence, List<Action> actions, Usage usage,
                        boolean degraded, String degradeReason) {
        this(sessionId, taskId, text, evidence, confidence, actions, usage, degraded, degradeReason,
                degraded ? TurnStatus.DEGRADED : TurnStatus.COMPLETED, List.of(), null, List.of());
    }

    /** 兼容 12 参构造点（无记忆变更）。 */
    public ChatResponse(String sessionId, String taskId, String text, List<Evidence> evidence,
                        Confidence confidence, List<Action> actions, Usage usage,
                        boolean degraded, String degradeReason,
                        TurnStatus status, List<String> steps, Clarification clarification) {
        this(sessionId, taskId, text, evidence, confidence, actions, usage, degraded, degradeReason,
                status, steps, clarification, List.of());
    }
}
