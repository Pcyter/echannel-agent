package com.nxch.agent.runtime.rdmp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 降级轮的未完成请求（会话属性 {@code pendingTurn}）：模型通道不可用或输出不完整时，
 * 记录该轮原始输入与意图；用户说「继续/重试」时重放该轮。
 * {@code mayHaveWritten=true} 表示中断前可能已调用写工具，重放前必须先只读核对真实状态。
 */
public record PendingTurn(
        String input,
        String intentKind,
        Long targetId,
        String reqCode,
        boolean mayHaveWritten,
        long createdAt
) {

    public static final String SESSION_ATTRIBUTE = "pendingTurn";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    public static PendingTurn of(String input, DialogueIntent intent, boolean mayHaveWritten) {
        return new PendingTurn(input,
                intent == null ? null : intent.kind(),
                intent == null ? null : intent.targetId(),
                intent == null ? null : intent.reqCode(),
                mayHaveWritten,
                System.currentTimeMillis());
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("input", input);
        root.put("intentKind", intentKind);
        root.put("targetId", targetId);
        root.put("reqCode", reqCode);
        root.put("mayHaveWritten", mayHaveWritten);
        root.put("createdAt", createdAt);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("待续跑轮次序列化失败", e);
        }
    }

    public static PendingTurn fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> m = MAPPER.readValue(json, MAP_TYPE);
            return new PendingTurn(
                    str(m.get("input")),
                    str(m.get("intentKind")),
                    m.get("targetId") instanceof Number n ? n.longValue() : null,
                    str(m.get("reqCode")),
                    Boolean.TRUE.equals(m.get("mayHaveWritten")),
                    m.get("createdAt") instanceof Number t ? t.longValue() : 0L);
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }
}
