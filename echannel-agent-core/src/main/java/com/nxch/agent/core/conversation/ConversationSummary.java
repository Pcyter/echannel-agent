package com.nxch.agent.core.conversation;

/**
 * 历史会话摘要，用于侧栏列表，不携带消息正文。
 *
 * @param sessionId  会话标识
 * @param title      会话标题（默认取首条用户消息，可重命名）
 * @param createdAt  创建时间（epoch 毫秒）
 * @param updatedAt  最近活跃时间（epoch 毫秒）
 * @param turnCount  已保存的轮次数
 * @param lastSnippet 末条助手正文的摘要
 */
public record ConversationSummary(
        String sessionId,
        String title,
        long createdAt,
        long updatedAt,
        int turnCount,
        String lastSnippet
) {

    public ConversationSummary {
        sessionId = sessionId == null ? "" : sessionId;
        title = title == null ? "" : title;
        lastSnippet = lastSnippet == null ? "" : lastSnippet;
    }
}
