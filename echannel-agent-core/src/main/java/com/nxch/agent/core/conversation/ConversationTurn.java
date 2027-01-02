package com.nxch.agent.core.conversation;

import com.nxch.agent.core.attachment.AttachmentRef;

import java.util.List;

/**
 * 一轮完整对话：用户输入 + 助手结果快照 + 该轮结束时的对话槽位。
 *
 * @param ts          轮次时间（epoch 毫秒）
 * @param user        用户输入原文
 * @param assistant   助手结果快照
 * @param slots       该轮结束后 {@code dialogueSlots} 的 JSON，续问恢复上下文用
 * @param attachments 该轮用户携带的附件引用；旧数据缺省为空列表（向后兼容）
 */
public record ConversationTurn(
        long ts,
        String user,
        AssistantSnapshot assistant,
        String slots,
        List<AttachmentRef> attachments
) {

    public ConversationTurn {
        user = user == null ? "" : user;
        assistant = assistant == null
                ? new AssistantSnapshot("", null, null, null, null, null, null, false, null)
                : assistant;
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    /** 兼容既有构造点（无附件）。 */
    public ConversationTurn(long ts, String user, AssistantSnapshot assistant, String slots) {
        this(ts, user, assistant, slots, List.of());
    }
}
