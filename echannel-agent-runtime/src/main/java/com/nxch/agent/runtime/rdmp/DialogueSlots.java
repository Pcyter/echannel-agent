package com.nxch.agent.runtime.rdmp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 会话内对话槽位快照（v2：按工具分域）。
 *
 * <p>v2 结构：{@code scopes}（工具名 → 域）+ {@code activeTool} + {@code lastCall}（最近一次调用入参快照，
 * 仅内部使用）。每个域持有自己的 fields/sources；一个工具的字段不被另一个工具的轮次继承。
 * v1 扁平 JSON（tool/fields/sources/missingFields）读入时归入旧 tool 对应的域，写回一律 v2。</p>
 *
 * <p>字段来源：{@code user}（用户原话抽取）、{@code resolved}（实体解析所得）、
 * {@code upstream}（上游工具结果确认）、{@code inferred}（模型推断，展示时须以「我理解为…」措辞标注）。
 * {@code page/size/version} 等内部调用参数由运行时白名单拦截，永不入槽。</p>
 *
 * <p>快照以 JSON 存入 {@code SessionData.attributes} 的固定键，跨请求由控制器统一回写；
 * 槽位只属于单个 sessionId，不做跨会话共享。</p>
 */
public record DialogueSlots(
        String activeTool,
        Map<String, Scope> scopes,
        Map<String, String> lastCall
) {

    public static final String SESSION_ATTRIBUTE = "dialogueSlots";
    public static final String SOURCE_USER = "user";
    public static final String SOURCE_RESOLVED = "resolved";
    public static final String SOURCE_UPSTREAM = "upstream";
    public static final String SOURCE_INFERRED = "inferred";

    /** 分页、每页条数、版本号等调用参数：永不入槽、不出现在用户可见摘要。 */
    private static final Set<String> INTERNAL_PARAMS = Set.of("page", "size", "version", "pageSize", "pageNum");

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    /** 单个工具域：fields 与 sources 一一对应。 */
    public record Scope(Map<String, String> fields, Map<String, String> sources) {
        public Scope {
            fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
            sources = sources == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(sources));
        }

        public static Scope empty() {
            return new Scope(Map.of(), Map.of());
        }

        public static Scope of(String name, String value, String source) {
            return new Scope(Map.of(name, value), Map.of(name, source));
        }
    }

    public DialogueSlots {
        scopes = scopes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(scopes));
        lastCall = lastCall == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(lastCall));
    }

    public static DialogueSlots empty() {
        return new DialogueSlots(null, Map.of(), Map.of());
    }

    /** 指定工具域，不存在时为空域。 */
    public Scope scope(String tool) {
        Scope scope = tool == null ? null : scopes.get(tool);
        return scope == null ? new Scope(Map.of(), Map.of()) : scope;
    }

    public boolean hasScope(String tool) {
        return tool != null && scopes.containsKey(tool);
    }

    /** 切换 activeTool（不删除任何域）。 */
    public DialogueSlots withTool(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return this;
        }
        if (!scopes.containsKey(toolName)) {
            Map<String, Scope> next = new LinkedHashMap<>(scopes);
            next.put(toolName, new Scope(Map.of(), Map.of()));
            return new DialogueSlots(toolName, next, lastCall);
        }
        return new DialogueSlots(toolName, scopes, lastCall);
    }

    /**
     * 向指定工具域写字段；后写覆盖同名旧值（同一会话内以用户最后一次表达为准）。
     * 内部调用参数白名单拦截；来源为 {@code inferred} 的自由文本须经运行时依据校验后再写入。
     */
    public DialogueSlots withField(String tool, String name, String value, String source) {
        if (tool == null || tool.isBlank() || name == null || name.isBlank() || value == null || value.isBlank()
                || INTERNAL_PARAMS.contains(name)) {
            return this;
        }
        Scope scope = scope(tool);
        Map<String, String> nextFields = new LinkedHashMap<>(scope.fields());
        Map<String, String> nextSources = new LinkedHashMap<>(scope.sources());
        nextFields.put(name, value);
        nextSources.put(name, source == null || source.isBlank() ? SOURCE_INFERRED : source);
        Map<String, Scope> nextScopes = new LinkedHashMap<>(scopes);
        nextScopes.put(tool, new Scope(nextFields, nextSources));
        return new DialogueSlots(activeTool, nextScopes, lastCall);
    }

    /** 记录最近一次工具调用入参快照（内部使用，不进用户可见摘要）。 */
    public DialogueSlots withLastCall(String tool, Map<String, ?> arguments) {
        if (tool == null || arguments == null) {
            return this;
        }
        Map<String, String> snapshot = new LinkedHashMap<>();
        arguments.forEach((k, v) -> {
            if (k != null && v != null) {
                snapshot.put(k, String.valueOf(v));
            }
        });
        Map<String, Scope> nextScopes = new LinkedHashMap<>(scopes);
        if (!nextScopes.containsKey(tool)) {
            nextScopes.put(tool, new Scope(Map.of(), Map.of()));
        }
        return new DialogueSlots(tool, nextScopes, snapshot);
    }

    /** 指定域中的字段值。 */
    public String value(String tool, String name) {
        return scope(tool).fields().get(name);
    }

    /** 指定域中的字段来源。 */
    public String source(String tool, String name) {
        return scope(tool).sources().get(name);
    }

    /** 指定域是否已持有该字段。 */
    public boolean has(String tool, String name) {
        return scope(tool).fields().containsKey(name);
    }

    /**
     * 全域查找字段值：供既有调用点过渡使用；有值域与 {@code activeTool} 一致时优先返回。
     */
    public Optional<String> valueOf(String name) {
        if (activeTool != null) {
            String inActive = scope(activeTool).fields().get(name);
            if (inActive != null) {
                return Optional.of(inActive);
            }
        }
        return scopes.values().stream()
                .flatMap(s -> s.fields().entrySet().stream()
                        .filter(e -> name.equals(e.getKey()))
                        .limit(1))
                .map(Map.Entry::getValue)
                .findFirst();
    }

    public boolean isEmpty() {
        return activeTool == null && scopes.isEmpty() && lastCall.isEmpty();
    }

    public String toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("v", 2);
        root.put("activeTool", activeTool);
        root.put("scopes", scopes);
        root.put("lastCall", lastCall);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("对话槽位序列化失败", e);
        }
    }

    /** 读 v1（扁平 tool/fields/sources/missingFields）与 v2（scopes）两种结构；解析失败回空槽位。 */
    @SuppressWarnings("unchecked")
    public static DialogueSlots fromJson(String json) {
        if (json == null || json.isBlank()) {
            return empty();
        }
        try {
            Map<String, Object> root = MAPPER.readValue(json, MAP_TYPE);
            Object version = root.get("v");
            if (version instanceof Number n && n.intValue() >= 2) {
                return readV2(root);
            }
            return readV1(root);
        } catch (Exception e) {
            return empty();
        }
    }

    private static DialogueSlots readV2(Map<String, Object> root) {
        Map<String, Scope> scopes = new LinkedHashMap<>();
        if (root.get("scopes") instanceof Map<?, ?> rawScopes) {
            rawScopes.forEach((tool, rawScope) -> {
                if (tool == null || !(rawScope instanceof Map<?, ?> raw)) {
                    return;
                }
                scopes.put(String.valueOf(tool), new Scope(strings(raw.get("fields")), strings(raw.get("sources"))));
            });
        }
        return new DialogueSlots(text(root.get("activeTool")), scopes, strings(root.get("lastCall")));
    }

    /** v1 扁平结构：归入旧 tool 对应的域；tool 为空时整表丢弃（历史会话无法归属工具域）。 */
    private static DialogueSlots readV1(Map<String, Object> root) {
        String tool = text(root.get("tool"));
        Map<String, String> fields = strings(root.get("fields"));
        Map<String, String> sources = strings(root.get("sources"));
        if (tool == null || tool.isBlank()) {
            return empty();
        }
        Map<String, Scope> scopes = new LinkedHashMap<>();
        scopes.put(tool, new Scope(fields, sources));
        return new DialogueSlots(tool, scopes, Map.of());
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

    /** 已收集信息的用户可读摘要文本（最多 4 项）：只输出业务字段，标注来源是否为推断。 */
    public List<String> factTexts(String tool) {
        Scope scope = scope(tool);
        List<String> parts = new ArrayList<>();
        scope.fields().forEach((field, value) -> {
            if (parts.size() < 4) {
                parts.add(field + "=" + value + (SOURCE_INFERRED.equals(scope.sources().get(field)) ? "（我理解的，如需修改请直接说）" : ""));
            }
        });
        return parts;
    }

    /** 收集指定域中来源为用户或解析所得的业务字段名。 */
    public Collection<String> userFacingFieldNames(String tool) {
        return scope(tool).fields().keySet().stream().toList();
    }
}
