package com.nxch.agent.app.dto;

import com.nxch.agent.core.attachment.AttachmentRef;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ChatRequest(
        @NotBlank(message = "sessionId 不能为空")
        String sessionId,

        @Size(max = 20000, message = "input 不得超过 20000 字符")
        String input,

        List<String> allowedTools,

        Integer maxRounds,

        List<AttachmentRef> attachments
) {
    public ChatRequest {
        input = input == null ? "" : input;
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    /** 兼容既有构造点（无附件）。 */
    public ChatRequest(String sessionId, String input, List<String> allowedTools, Integer maxRounds) {
        this(sessionId, input, allowedTools, maxRounds, List.of());
    }

    /**
     * 有效输入判定：纯文本为空时，只要携带了附件即视为有效输入（仅附件也能发送）；
     * 既无文本也无附件时仍按原契约拒绝。
     */
    @AssertTrue(message = "input 不能为空")
    public boolean isInputPresent() {
        return !input.isBlank() || !attachments.isEmpty();
    }
}
