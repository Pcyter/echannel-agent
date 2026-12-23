package com.nxch.agent.app.rdmp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 可生成字段的确定性补全规则。
 *
 * <p>只对声明为 {@link ToolFieldPolicy.Kind#GENERABLE} 的字段生效，且必须出现用户明示授权表达；
 * 不推断名称、描述、负责人等业务语义字段。项目管理能力下线后，三需求工具暂无 GENERABLE 字段，
 * 该机制保留给未来新增的可生成字段。</p>
 */
public final class FieldDerivation {

    public static final String GENERATE_SENTINEL = "__GENERATE__";

    private static final Pattern GENERATION_INTENT = Pattern.compile(
            "你来生成|由你来生成|你生成|自动生成|由你生成|帮忙生成|帮我生成|你定|你决定");

    private FieldDerivation() {
    }

    public static boolean hasGenerationIntent(String text) {
        return text != null && GENERATION_INTENT.matcher(text).find();
    }

    public static boolean isGenerationValue(Object raw) {
        return raw != null && GENERATE_SENTINEL.equals(String.valueOf(raw).trim());
    }

    /**
     * 按字段策略补全可生成字段；用户已给出的值优先，未被授权时保持缺失。
     */
    public static Map<String, String> derive(String tool,
                                             String userInput,
                                             String feedback,
                                             DialogueSlots slots,
                                             Map<String, Object> arguments) {
        Map<String, String> derived = new LinkedHashMap<>();
        boolean authorized = hasGenerationIntent(userInput) || hasGenerationIntent(feedback);
        // 规划器尚未选定工具时也要能补全候选字段
        List<String> candidateTools = tool == null ? ToolFieldPolicy.generableTools() : List.of(tool);
        for (String candidate : candidateTools) {
            for (String field : ToolFieldPolicy.generableFields(candidate)) {
                if (slots != null && DialogueSlots.SOURCE_USER.equals(slots.source(field))) {
                    continue;
                }
                // 已由系统生成过就不再重复生成，避免循环空转
                if (slots != null && DialogueSlots.SOURCE_SYSTEM.equals(slots.source(field))
                        && !hasGenerationIntent(feedback)) {
                    continue;
                }
                Object argument = arguments == null ? null : arguments.get(field);
                if (argument != null && !isGenerationValue(argument)) {
                    continue;
                }
                if (!authorized && !isGenerationValue(argument)) {
                    continue;
                }
                // 暂无内置生成器：新增 GENERABLE 字段时在此登记确定性生成规则
            }
        }
        return derived;
    }
}
