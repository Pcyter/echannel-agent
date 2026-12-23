package com.nxch.agent.core.conversation;

/**
 * 一轮完整对话：用户输入 + 助手结果快照 + 该轮结束时的对话槽位。
 *
 * @param ts        轮次时间（epoch 毫秒）
 * @param user      用户输入原文
 * @param assistant 助手结果快照
 * @param slots     该轮结束后 {@code dialogueSlots} 的 JSON，续问恢复上下文用
 */
public record ConversationTurn(
        long ts,
        String user,
        AssistantSnapshot assistant,
        String slots
) {

    public ConversationTurn {
        user = user == null ? "" : user;
        assistant = assistant == null
                ? new AssistantSnapshot("", null, null, null, null, null, null, false, null)
                : assistant;
    }
}
