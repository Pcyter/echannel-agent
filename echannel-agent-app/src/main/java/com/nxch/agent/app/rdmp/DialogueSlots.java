package com.nxch.agent.app.rdmp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会话内对话槽位快照：当前工具意图、已收集字段、字段来源与待确认字段。
 *
 * <p>快照以 JSON 存入 {@code SessionData.attributes} 的固定键，跨请求由控制器统一回写；
 * 槽位只属于单个 sessionId，不做跨会话共享。</p>
 */
public record DialogueSlots(
        String tool,
        Map<String, String> fields,
        Map<String, String> sources,
        List<String> missingFields
) {

    public static final String SESSION_ATTRIBUTE = "dialogueSlots";
    public static final String SOURCE_USER = "user";
    public static final String SOURCE_SYSTEM = "system-generated";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    public DialogueSlots {
        fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        sources = sources == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(sources));
        missingFields = missingFields == null ? List.of() : List.copyOf(missingFields);
    }

    public static DialogueSlots empty() {
        return new DialogueSlots(null, Map.of(), Map.of(), List.of());
    }

    public DialogueSlots withTool(String toolName) {
        return new DialogueSlots(toolName, fields, sources, missingFields);
    }

    /** 用户显式给出的值覆盖同名旧值；系统推导的值不覆盖用户值。 */
    public DialogueSlots withField(String name, String value, String source) {
        if (name == null || value == null || value.isBlank()) {
            return this;
        }
        if (SOURCE_SYSTEM.equals(source) && SOURCE_USER.equals(source(name))) {
            return this;
        }
        Map<String, String> nextFields = new LinkedHashMap<>(fields);
        Map<String, String> nextSources = new LinkedHashMap<>(sources);
        nextFields.put(name, value);
        nextSources.put(name, source);
        return new DialogueSlots(tool, nextFields, nextSources, missingFields);
    }

    public DialogueSlots withMissingFields(Collection<String> names) {
        List<String> next = names == null ? List.of() : names.stream().filter(s -> s != null && !s.isBlank()).toList();
        return new DialogueSlots(tool, fields, sources, next);
    }

    public String value(String name) {
        return fields.get(name);
    }

    public String source(String name) {
        return sources.get(name);
    }

    public boolean has(String name) {
        return fields.containsKey(name);
    }

    public boolean isEmpty() {
        return tool == null && fields.isEmpty() && sources.isEmpty() && missingFields.isEmpty();
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("tool", tool);
        root.put("fields", fields);
        root.put("sources", sources);
        root.put("missingFields", missingFields);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("对话槽位序列化失败", e);
        }
    }

    public static DialogueSlots fromJson(String json) {
        if (json == null || json.isBlank()) {
            return empty();
        }
        try {
            Map<String, Object> root = MAPPER.readValue(json, MAP_TYPE);
            return new DialogueSlots(
                    text(root.get("tool")),
                    strings(root.get("fields")),
                    strings(root.get("sources")),
                    texts(root.get("missingFields")));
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

    private static List<String> texts(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
    }
}
