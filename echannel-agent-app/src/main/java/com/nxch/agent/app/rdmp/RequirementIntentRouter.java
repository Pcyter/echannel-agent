package com.nxch.agent.app.rdmp;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性中文意图路由：识别「新增/审批/查询需求」并抽取槽位。
 * 未命中返回 NONE，不猜测、不执行写操作。规则与 api-contract.md 对齐。
 */
@Component
public class RequirementIntentRouter {

    private static final List<String> CREATE_WORDS = List.of("新增", "新建", "创建", "提需求", "提个需求", "提一条需求");
    private static final List<String> APPROVE_WORDS = List.of("审批", "通过", "批准", "审核通过");
    private static final List<String> QUERY_WORDS = List.of("查询", "查一下", "查", "列出", "列一下", "有哪些", "看看", "检索");

    /** 字段别名 → 规范化 key。 */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("projectid", "projectId"), Map.entry("项目", "projectId"), Map.entry("项目id", "projectId"),
            Map.entry("title", "title"), Map.entry("标题", "title"),
            Map.entry("description", "description"), Map.entry("描述", "description"),
            Map.entry("type", "type"), Map.entry("类型", "type"),
            Map.entry("priority", "priority"), Map.entry("优先级", "priority"),
            Map.entry("owner", "owner"), Map.entry("负责人", "owner"),
            Map.entry("reviewer", "reviewer"), Map.entry("审批人", "reviewer"),
            Map.entry("expectdate", "expectDate"), Map.entry("期望日期", "expectDate"), Map.entry("日期", "expectDate"),
            Map.entry("id", "id"), Map.entry("编号id", "id"),
            Map.entry("reqcode", "reqCode"), Map.entry("需求编号", "reqCode"),
            Map.entry("version", "version"), Map.entry("版本", "version"),
            Map.entry("remark", "remark"), Map.entry("备注", "remark"), Map.entry("说明", "remark"),
            Map.entry("status", "status"), Map.entry("状态", "status"),
            Map.entry("keyword", "keyword"), Map.entry("关键字", "keyword"), Map.entry("关键词", "keyword"),
            Map.entry("page", "page"), Map.entry("页", "page"),
            Map.entry("size", "size"), Map.entry("每页", "size"));

    /** 匹配 "键:值" / "键=值" / "键：值"（值不含空白与常见分隔符）。 */
    private static final Pattern SLOT = Pattern.compile("([\\p{L}\\p{N}_]+)\\s*[:：=]\\s*([^\\s,，;；]+)");

    public RequirementIntent parse(String input) {
        if (input == null || input.isBlank()) {
            return RequirementIntent.none();
        }
        String text = input.trim();
        RequirementIntent.Kind kind = detectKind(text);
        if (kind == RequirementIntent.Kind.NONE) {
            return RequirementIntent.none();
        }
        Map<String, String> slots = extractSlots(text);
        return new RequirementIntent(kind, slots);
    }

    private RequirementIntent.Kind detectKind(String text) {
        boolean hasReq = text.contains("需求");
        if (!hasReq) {
            return RequirementIntent.Kind.NONE;
        }
        if (containsAny(text, APPROVE_WORDS)) {
            return RequirementIntent.Kind.APPROVE;
        }
        if (containsAny(text, CREATE_WORDS)) {
            return RequirementIntent.Kind.CREATE;
        }
        if (containsAny(text, QUERY_WORDS)) {
            return RequirementIntent.Kind.QUERY;
        }
        return RequirementIntent.Kind.NONE;
    }

    private static boolean containsAny(String text, List<String> words) {
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, String> extractSlots(String text) {
        Map<String, String> slots = new LinkedHashMap<>();
        Matcher m = SLOT.matcher(text);
        while (m.find()) {
            String key = ALIASES.get(m.group(1).toLowerCase());
            if (key != null) {
                slots.put(key, m.group(2));
            }
        }
        // 裸数字：作为审批目标 id（仅 APPROVE 且未显式给 id 时由运行时消费）
        if (!slots.containsKey("id")) {
            Matcher bare = Pattern.compile("(?:需求|id)\\s*#?\\s*(\\d{1,9})").matcher(text);
            if (bare.find()) {
                slots.put("id", bare.group(1));
            }
        }
        return slots;
    }
}
