package com.nxch.agent.runtime.rdmp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 跨轮待办意图（会话属性 {@code dialogueIntent}）：记录用户想做什么、已解析目标与已收集字段。
 * 缺参时保留，不因一轮追问而清空；与 {@link DialogueSlots} 分离，因为槽位语义是「最近一次工具」，
 * 会被每次工具调用覆盖，无法表达「想做但还没做」。
 */
public record DialogueIntent(
        String kind,
        Long targetId,
        String reqCode,
        String status,
        Integer version,
        Map<String, String> fields,
        int clarificationCount,
        String lastMissing
) {

    public static final String SESSION_ATTRIBUTE = "dialogueIntent";
    public static final String QUERY = "QUERY";
    public static final String CREATE = "CREATE";
    public static final String APPROVE = "APPROVE";
    public static final String REJECT = "REJECT";
    public static final String ANSWER = "ANSWER";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    public DialogueIntent {
        fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    public static DialogueIntent empty() {
        return new DialogueIntent(null, null, null, null, null, Map.of(), 0, null);
    }

    public boolean active() {
        return kind != null && !ANSWER.equals(kind);
    }

    public DialogueIntent withKind(String newKind) {
        return new DialogueIntent(newKind, targetId, reqCode, status, version, fields,
                clarificationCount, lastMissing);
    }

    public DialogueIntent withTarget(ResolvedReference ref) {
        if (ref == null) {
            return this;
        }
        return new DialogueIntent(kind, ref.id(), ref.reqCode(), ref.status(), ref.version(), fields,
                clarificationCount, lastMissing);
    }

    public DialogueIntent withField(String name, String value) {
        if (name == null || value == null || value.isBlank()) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(fields);
        next.put(name, value);
        return new DialogueIntent(kind, targetId, reqCode, status, version, next,
                clarificationCount, lastMissing);
    }

    /** 记录一次追问：同一字段再次追问时计数累加，供重复追问抑制换策略。 */
    public DialogueIntent withClarification(String missing) {
        int count = missing != null && missing.equals(lastMissing) ? clarificationCount + 1 : 1;
        return new DialogueIntent(kind, targetId, reqCode, status, version, fields, count, missing);
    }

    /** 字段已补齐或本轮已执行完成：清空重复追问计数，避免后续轮次误入「还是要确认」分支。 */
    public DialogueIntent withClarificationCleared() {
        if (clarificationCount == 0 && lastMissing == null) {
            return this;
        }
        return new DialogueIntent(kind, targetId, reqCode, status, version, fields, 0, null);
    }

    public String field(String name) {
        return fields.get(name);
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("kind", kind);
        root.put("targetId", targetId);
        root.put("reqCode", reqCode);
        root.put("status", status);
        root.put("version", version);
        root.put("fields", fields);
        root.put("clarificationCount", clarificationCount);
        root.put("lastMissing", lastMissing);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("对话意图序列化失败", e);
        }
    }

    public static DialogueIntent fromJson(String json) {
        if (json == null || json.isBlank()) {
            return empty();
        }
        try {
            Map<String, Object> m = MAPPER.readValue(json, MAP_TYPE);
            return new DialogueIntent(
                    text(m.get("kind")),
                    m.get("targetId") instanceof Number n ? n.longValue() : null,
                    text(m.get("reqCode")),
                    text(m.get("status")),
                    m.get("version") instanceof Number v ? v.intValue() : null,
                    strings(m.get("fields")),
                    m.get("clarificationCount") instanceof Number c ? c.intValue() : 0,
                    text(m.get("lastMissing")));
        } catch (Exception e) {
            return empty();
        }
    }

    private static String text(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    private static Map<String, String> strings(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        map.forEach((k, v) -> out.put(String.valueOf(k), v == null ? "" : String.valueOf(v)));
        return out;
    }
}
