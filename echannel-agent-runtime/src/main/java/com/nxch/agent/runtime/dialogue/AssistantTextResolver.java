package com.nxch.agent.runtime.dialogue;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;

import java.util.List;
import java.util.Optional;

/**
 * 从 AgentScope 消息序列里取出「可以直接给用户看的一句话」（design.md D7）。
 *
 * <p>纯文本通道（mock 与部分内网模型）不会产出工具调用，只回一段文本；
 * 这里只负责判断"有没有可用的自然回答"：有则原样交给文案层，没有则让调用方走降级，
 * 不做任何拼接、模板或润色，避免把模型原话改写坏。</p>
 */
public final class AssistantTextResolver {

    private AssistantTextResolver() {
    }

    /** 最后一个助手消息里的非空文本；没有则空。 */
    public static Optional<String> lastAssistantText(List<Msg> messages) {
        if (messages == null) {
            return Optional.empty();
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            Msg msg = messages.get(i);
            if (msg == null || msg.getRole() != MsgRole.ASSISTANT) {
                continue;
            }
            String text = msg.getTextContent();
            if (text != null && !text.isBlank()) {
                return Optional.of(text.strip());
            }
        }
        return Optional.empty();
    }
}
