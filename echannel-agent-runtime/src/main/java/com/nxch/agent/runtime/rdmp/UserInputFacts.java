package com.nxch.agent.runtime.rdmp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从用户本轮原话与近期用户消息中确定性抽取业务事实。
 *
 * <p>只有这里抽出的值与实体解析结果才允许以 {@code user}/{@code resolved} 来源落槽；
 * 模型给的关键词、标题等自由文本必须能在原话中找到依据，否则按 {@code inferred} 或丢弃处理。
 * 分页、版本号等内部参数不在抽取范围内。</p>
 */
public final class UserInputFacts {

    /** 纠正话术：用户指出上一步已提交/已处理，或指代上一条需求。 */
    private static final List<String> CORRECTION_WORDS = List.of(
            "上一步已经提交", "已经提交过", "提交过了", "刚才那条", "就是它", "就是这个",
            "上一条", "刚才的需求", "刚才那个", "你没听懂", "怎么还问");

    /** 续跑词表。 */
    private static final List<String> RESUME_WORDS = List.of(
            "继续", "重试", "再来一次", "接着", "重新来", "再试一次");

    private static final Pattern PRIORITY = Pattern.compile("(?:优先级|priority)\\s*[:：=]?\\s*(P[0-3]|高|中|低|HIGH|MEDIUM|LOW)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern STATUS = Pattern.compile("(?:状态|status)\\s*[:：=]?\\s*"
            + "(DRAFT|REVIEWING|SCHEDULED|DEVELOPING|ACCEPTED|CLOSED|CANCELLED|草稿|评审中|待评审|已排期|开发中|已验收|已关闭|已驳回|REJECTED)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern KEYWORD = Pattern.compile("(?:关键词|关键字|按标题|标题包含|搜索|检索)\\s*[:：=]?\\s*"
            + "([\\p{L}\\p{N}\\-]{2,40})");
    private static final Pattern REMARK_AFTER = Pattern.compile(
            "(?:意见|备注|原因)\\s*(?:是|为|：|:)?\\s*([^，。；;\\n]{2,100})");
    /** 标题允许包含中文逗号；遇到「，描述…」「，优先级…」等下一个字段标签时才截断。 */
    private static final Pattern TITLE_AFTER = Pattern.compile(
            "(?:需求标题|标题)\\s*(?:是|为|叫|：|:)?\\s*([^。；;\\n]{2,120})");
    private static final Pattern DESCRIPTION_AFTER = Pattern.compile(
            "(?:需求描述|描述)\\s*(?:是|为|：|:)?\\s*([^。；;\\n]{2,200})");
    private static final Pattern INLINE_FIELD_BOUNDARY = Pattern.compile(
            "[，,]\\s*(?:需求描述|描述|优先级|类型|负责人|评审人|期望日期|备注|状态)"
                    + "(?=\\s*(?:是|为|[：:]|你来|你写|你补|帮我|自动|由你|[A-Za-z0-9\\s]))");
    private static final Pattern DELEGATED_DESCRIPTION = Pattern.compile(
            "^(?:你来写|你写|你补|帮我写|帮我补|自动生成|由你写|由你补|自由发挥).*");

    /** 本轮原话中可确认的字段 → 值（已归一化 priority/status 为上游 code）。 */
    public Map<String, String> extract(String input) {
        Map<String, String> out = new LinkedHashMap<>();
        if (input == null || input.isBlank()) {
            return out;
        }
        Matcher priority = PRIORITY.matcher(input);
        if (priority.find()) {
            out.put("priority", normalizePriority(priority.group(1)));
        }
        Matcher status = STATUS.matcher(input);
        if (status.find()) {
            out.put("status", normalizeStatus(status.group(1)));
        }
        Matcher keyword = KEYWORD.matcher(input);
        if (keyword.find()) {
            out.put("keyword", keyword.group(1).trim());
        }
        Matcher remark = REMARK_AFTER.matcher(input);
        if (remark.find()) {
            out.put("remark", remark.group(1).trim());
        }
        Matcher title = TITLE_AFTER.matcher(input);
        if (title.find()) {
            String value = cutInlineField(title.group(1).trim());
            value = stripQuotes(value);
            if (!value.isBlank()) {
                out.put("title", value);
            }
        }
        Matcher description = DESCRIPTION_AFTER.matcher(input);
        if (description.find()) {
            String value = cutInlineField(description.group(1).trim());
            // 「描述你来写」是让系统代写描述，不是用户给出的描述文本
            if (!value.isBlank() && !DELEGATED_DESCRIPTION.matcher(value).matches()) {
                out.put("description", stripQuotes(value));
            }
        }
        return out;
    }

    private static String cutInlineField(String raw) {
        Matcher boundary = INLINE_FIELD_BOUNDARY.matcher(raw);
        String value = boundary.find() ? raw.substring(0, boundary.start()) : raw;
        return value.replaceAll("[，,、\\s]+$", "").trim();
    }

    private static String stripQuotes(String raw) {
        String value = raw == null ? "" : raw.trim();
        value = value.replaceAll("^[「『“\"'《]+", "").replaceAll("[」』”\"'》]+$", "");
        return value.trim();
    }

    /** 模型给出的自由文本值是否能在本轮输入或近 N 轮用户消息中找到子串依据。 */
    public static boolean hasTextualBasis(String value, String currentInput, List<String> recentUserMessages) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String needle = value.trim();
        if (contains(currentInput, needle)) {
            return true;
        }
        return recentUserMessages != null && recentUserMessages.stream().anyMatch(m -> contains(m, needle));
    }

    private static boolean contains(String text, String needle) {
        return text != null && text.toUpperCase().contains(needle.toUpperCase());
    }

    public static boolean isCorrection(String input) {
        return containsAny(input, CORRECTION_WORDS);
    }

    /** 续跑词命中：去掉标点空白后整句就是续跑词或其简单组合。 */
    public static boolean isResumeRequest(String input) {
        if (input == null) {
            return false;
        }
        String normalized = input.replaceAll("[\\s，。！？、,.!?]", "");
        if (normalized.isEmpty() || normalized.length() > 12) {
            return false;
        }
        return RESUME_WORDS.stream().anyMatch(w -> normalized.equals(w)
                || normalized.equals(w + "一下") || normalized.equals("请" + w));
    }

    /** 识别本轮意图：驳回优先于通过，其次创建、查询；无明确需求动作时 ANSWER。 */
    public static String detectIntent(String input) {
        if (input == null) {
            return DialogueIntent.ANSWER;
        }
        String t = input;
        if (containsAny(t, List.of("驳回", "不通过", "评审拒绝", "拒绝该需求"))) {
            return DialogueIntent.REJECT;
        }
        if (containsAny(t, List.of("审批", "通过", "批准", "同意执行", "提交评审"))) {
            return DialogueIntent.APPROVE;
        }
        if (containsAny(t, List.of("新建", "创建", "新增", "提需求", "提个需求", "帮我建", "建一条", "建一个", "建个", "建需求"))) {
            return DialogueIntent.CREATE;
        }
        if (containsAny(t, List.of("查询", "查一下", "查", "列出", "有哪些", "看看", "检索", "进度", "状态"))) {
            return DialogueIntent.QUERY;
        }
        return DialogueIntent.ANSWER;
    }

    private static boolean containsAny(String text, List<String> words) {
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizePriority(String raw) {
        return switch (raw.toUpperCase()) {
            case "高", "HIGH" -> "P1";
            case "中", "MEDIUM" -> "P2";
            case "低", "LOW" -> "P3";
            default -> raw.toUpperCase();
        };
    }

    private static String normalizeStatus(String raw) {
        return switch (raw) {
            case "草稿" -> "DRAFT";
            case "评审中", "待评审" -> "REVIEWING";
            case "已排期" -> "SCHEDULED";
            case "开发中" -> "DEVELOPING";
            case "已验收" -> "ACCEPTED";
            case "已关闭" -> "CLOSED";
            case "已驳回" -> "REJECTED";
            default -> raw.toUpperCase();
        };
    }
}
