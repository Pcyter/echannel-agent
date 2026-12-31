package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.tool.ToolContext;
import io.agentscope.core.agent.RuntimeContext;

import java.util.Set;

/**
 * 单次对话调用的授权与审计载体。随 AgentScope 的 {@link RuntimeContext} 透传至工具调用，
 * 使授权判定跟随调用而非绑定在 agent 实例上；本载体不进入 {@code AgentState}。
 */
public record DialogueRunContext(
        Set<String> allowedTools,
        ToolContext toolContext,
        ToolRunRecorder recorder,
        String userId,
        String sessionId,
        String taskId
) {

    public DialogueRunContext {
        allowedTools = allowedTools == null ? Set.of() : Set.copyOf(allowedTools);
    }

    /** 从当前调用上下文取回载体；缺失时返回 null，由调用方按默认拒绝处理。 */
    public static DialogueRunContext from(RuntimeContext runtimeContext) {
        return runtimeContext == null ? null : runtimeContext.get(DialogueRunContext.class);
    }
}
