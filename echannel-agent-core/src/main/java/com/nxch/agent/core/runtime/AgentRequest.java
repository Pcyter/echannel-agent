package com.nxch.agent.core.runtime;

import com.nxch.agent.core.attachment.ResolvedAttachment;

import java.util.List;
import java.util.Map;

/**
 * 一次 Agent 调用的入参。
 *
 * @param allowedTools 会话内允许调用的工具白名单；为空表示仅允许 READ_ONLY
 * @param maxRounds    最大推理轮次，超限强制收口
 * @param attachments  已解析的多模态附件（图片 Data URI / 文档提取文本）；为空表示纯文本
 */
public record AgentRequest(
        String sessionId,
        String input,
        List<String> allowedTools,
        Map<String, Object> variables,
        int maxRounds,
        List<ResolvedAttachment> attachments
) {

    public static final int DEFAULT_MAX_ROUNDS = 8;
    public static final int HARD_MAX_ROUNDS = 16;

    public AgentRequest {
        if ((input == null || input.isBlank()) && (attachments == null || attachments.isEmpty())) {
            throw new IllegalArgumentException("input 不能为空");
        }
        input = input == null ? "" : input;
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        variables = variables == null ? Map.of() : Map.copyOf(variables);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        if (maxRounds <= 0) {
            maxRounds = DEFAULT_MAX_ROUNDS;
        }
        if (maxRounds > HARD_MAX_ROUNDS) {
            throw new IllegalArgumentException("maxRounds 不得超过 " + HARD_MAX_ROUNDS);
        }
    }

    /** 兼容既有构造点（无附件）。 */
    public AgentRequest(String sessionId, String input, List<String> allowedTools,
                        Map<String, Object> variables, int maxRounds) {
        this(sessionId, input, allowedTools, variables, maxRounds, List.of());
    }

    public static AgentRequest of(String sessionId, String input) {
        return new AgentRequest(sessionId, input, List.of(), Map.of(), DEFAULT_MAX_ROUNDS);
    }
}
