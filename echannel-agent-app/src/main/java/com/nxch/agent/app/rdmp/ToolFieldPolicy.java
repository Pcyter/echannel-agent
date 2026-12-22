package com.nxch.agent.app.rdmp;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具入参的字段策略声明。
 *
 * <p>只描述「哪些字段必须用户提供、哪些可在用户授权后由系统生成」，不替代工具自身的强类型校验；
 * 未声明的字段一律按 OPTIONAL 处理，避免把可选参数误判为缺失。</p>
 */
public final class ToolFieldPolicy {

    public enum Kind {
        /** 必须由用户提供，缺失时定向追问，不得猜测 */
        REQUIRED_USER,
        /** 用户明示授权生成意图后可由系统确定性生成 */
        GENERABLE,
        /** 可选字段，不参与缺失判定 */
        OPTIONAL
    }

    private static final Map<String, Map<String, Kind>> POLICIES = policies();

    private ToolFieldPolicy() {
    }

    private static Map<String, Map<String, Kind>> policies() {
        Map<String, Map<String, Kind>> all = new LinkedHashMap<>();
        all.put("rdmp_project_create", Map.of(
                "projectCode", Kind.GENERABLE,
                "name", Kind.REQUIRED_USER,
                "description", Kind.OPTIONAL,
                "owner", Kind.OPTIONAL));
        all.put("rdmp_requirement_create", Map.of(
                "title", Kind.REQUIRED_USER,
                "description", Kind.OPTIONAL,
                "type", Kind.OPTIONAL,
                "priority", Kind.OPTIONAL,
                "owner", Kind.OPTIONAL,
                "reviewer", Kind.OPTIONAL,
                "expectDate", Kind.OPTIONAL));
        all.put("rdmp_requirement_approve", Map.of(
                "id", Kind.REQUIRED_USER,
                "remark", Kind.OPTIONAL,
                "version", Kind.OPTIONAL));
        all.put("rdmp_project_archive", Map.of("id", Kind.REQUIRED_USER));
        all.put("rdmp_requirement_query", Map.of());
        all.put("rdmp_project_query", Map.of());
        return Collections.unmodifiableMap(all);
    }

    public static Kind kind(String tool, String field) {
        if (tool == null || field == null) {
            return Kind.OPTIONAL;
        }
        Map<String, Kind> fields = POLICIES.get(tool);
        return fields == null ? Kind.OPTIONAL : fields.getOrDefault(field, Kind.OPTIONAL);
    }

    /** 用户必须提供且当前仍未收集的字段。 */
    public static List<String> missingUserFields(String tool, DialogueSlots slots) {
        Map<String, Kind> fields = POLICIES.getOrDefault(tool, Map.of());
        return fields.entrySet().stream()
                .filter(e -> e.getValue() == Kind.REQUIRED_USER)
                .map(Map.Entry::getKey)
                .filter(name -> slots == null || !slots.has(name))
                .toList();
    }

    /** 声明为 REQUIRED_USER 的字段名。 */
    public static List<String> requiredUserFields(String tool) {
        Map<String, Kind> fields = POLICIES.getOrDefault(tool, Map.of());
        return fields.entrySet().stream()
                .filter(e -> e.getValue() == Kind.REQUIRED_USER)
                .map(Map.Entry::getKey)
                .toList();
    }

    /** 声明了可生成字段的工具；规划器尚未选定工具时用于推断候选字段。 */
    public static List<String> generableTools() {
        return POLICIES.entrySet().stream()
                .filter(e -> e.getValue().values().contains(Kind.GENERABLE))
                .map(Map.Entry::getKey)
                .toList();
    }

    /** 声明为 GENERABLE 的字段名。 */
    public static List<String> generableFields(String tool) {
        Map<String, Kind> fields = POLICIES.getOrDefault(tool, Map.of());
        return fields.entrySet().stream()
                .filter(e -> e.getValue() == Kind.GENERABLE)
                .map(Map.Entry::getKey)
                .toList();
    }
}
