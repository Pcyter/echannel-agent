package com.nxch.agent.app.rdmp;

import com.nxch.agent.core.tool.ToolException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * 可生成字段的确定性补全规则。
 *
 * <p>只对声明为 {@link ToolFieldPolicy.Kind#GENERABLE} 的字段生效，且必须出现用户明示授权表达；
 * 不推断名称、描述、负责人等业务语义字段。</p>
 */
public final class FieldDerivation {

    public static final String GENERATE_SENTINEL = "__GENERATE__";

    private static final Pattern GENERATION_INTENT = Pattern.compile(
            "你来生成|由你来生成|你生成|自动生成|由你生成|帮忙生成|帮我生成|你定|你决定");
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9_-]{1,32}$");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private FieldDerivation() {
    }

    public static boolean hasGenerationIntent(String text) {
        return text != null && GENERATION_INTENT.matcher(text).find();
    }

    public static boolean isGenerationValue(Object raw) {
        return raw != null && GENERATE_SENTINEL.equals(String.valueOf(raw).trim());
    }

    public static boolean validCode(String code) {
        return code != null && CODE_PATTERN.matcher(code).matches();
    }

    /**
     * 生成与上次不同的项目编码：PROJ + yyyyMMddHHmmss + 4 位大写十六进制（共 22 字符）。
     */
    public static String generateProjectCode(String exclude) {
        String code;
        do {
            String suffix = String.format(Locale.ROOT, "%04X", ThreadLocalRandom.current().nextInt(0x10000));
            code = "PROJ" + LocalDateTime.now().format(STAMP) + suffix;
        } while (code.equals(exclude));
        return code;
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
        // 规划器尚未选定工具时也要能补全候选字段，否则「编码你来生成」会在首轮被直接澄清掉
        List<String> candidateTools = tool == null ? ToolFieldPolicy.generableTools() : List.of(tool);
        for (String candidate : candidateTools) {
            for (String field : ToolFieldPolicy.generableFields(candidate)) {
            if (slots != null && DialogueSlots.SOURCE_USER.equals(slots.source(field))) {
                continue;
            }
            // 已由系统生成过就不再重复生成，避免循环空转；重复编码由运行时单独反馈重试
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
                if ("projectCode".equals(field)) {
                    String previous = slots == null ? null : slots.value(field);
                    String generated = generateProjectCode(
                            DialogueSlots.SOURCE_SYSTEM.equals(slots == null ? null : slots.source(field)) ? previous : null);
                    derived.put(field, generated);
                }
            }
        }
        return derived;
    }

    /** 上游重复编码错误是可反馈状态，允许重新生成一个候选编码。 */
    public static boolean isRetryableDuplicate(ToolException e) {
        if (e == null) {
            return false;
        }
        String message = e.getMessage() == null ? "" : e.getMessage();
        return message.contains("1004") || message.contains("重复");
    }
}
