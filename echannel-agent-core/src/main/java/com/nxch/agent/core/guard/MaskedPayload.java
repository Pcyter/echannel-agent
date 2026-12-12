package com.nxch.agent.core.guard;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 脱敏后的载荷。content 是唯一允许出网的内容，原文不得保留在对象内。
 */
public record MaskedPayload(
        String content,
        DataClass dataClass,
        List<String> maskedFields
) {

    public MaskedPayload {
        maskedFields = maskedFields == null ? List.of() : List.copyOf(maskedFields);
    }

    public long sizeBytes() {
        return content == null ? 0 : content.getBytes(StandardCharsets.UTF_8).length;
    }
}
