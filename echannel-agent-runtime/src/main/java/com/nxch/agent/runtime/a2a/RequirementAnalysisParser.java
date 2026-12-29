package com.nxch.agent.runtime.a2a;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 结构化分析产物解析：把问答运行时的中文回答拆成摘要、风险点与建议三段。
 *
 * <p>模型输出结构不稳定，解析采取「先按小标题分节、再按行与分号切条」的宽松策略：
 * 分不清结构时只输出摘要，绝不用自由文本猜测填充风险点或建议（design D4 的诚实口径）。</p>
 */
final class RequirementAnalysisParser {

    /** 摘要长度上限（字符）。 */
    static final int SUMMARY_MAX = 500;
    /** 单条风险/建议长度上限（字符）。 */
    static final int ITEM_MAX = 120;
    /** 风险/建议条数上限。 */
    static final int LIST_MAX = 5;

    /** 结构化回答缺失时的兜底摘要，保证调用方拿到的 summary 永不为空。 */
    static final String EMPTY_SUMMARY = "已完成只读需求分析，暂无可展示的中文摘要。";

    private static final Pattern URL = Pattern.compile("https?://\\S+");
    private static final Pattern EXCEPTION =
            Pattern.compile("(?i)(?:[a-z0-9_.$]+\\.)?[a-z0-9_$]*Exception(?::[^\\s，。；]{0,40})?");
    private static final Pattern INTERNAL =
            Pattern.compile("(?i)(system\\s*prompt|思维链|chain[- ]of[- ]thought)[^。；;\\n]{0,40}");
    private static final Pattern LIST_PREFIX =
            Pattern.compile("^\\s*(?:[-*·•]|\\d+\\s*[.、)）])\\s*");
    private static final Pattern LABEL_NOISE = Pattern.compile("[\\s*#【】\\[\\]]");

    private static final List<String> SUMMARY_KEYS = List.of("分析摘要", "摘要", "结论");
    private static final List<String> RISK_KEYS = List.of("风险点", "风险");
    private static final List<String> SUGGESTION_KEYS = List.of("建议", "改进建议");

    private static final String KIND_SUMMARY = "summary";
    private static final String KIND_RISK = "risk";
    private static final String KIND_SUGGESTION = "suggestion";

    private RequirementAnalysisParser() {
    }

    /** 解析结果：摘要必有（可能为兜底文案），风险点与建议可为空列表。 */
    record Parsed(String summary, List<String> risks, List<String> suggestions) {

        Parsed {
            summary = summary == null ? "" : summary;
            risks = risks == null ? List.of() : List.copyOf(risks);
            suggestions = suggestions == null ? List.of() : List.copyOf(suggestions);
        }
    }

    /**
     * 解析模型中文输出。
     *
     * @param raw 模型输出原文，可为 {@code null}
     * @return 摘要 + 风险点 + 建议；结构不可识别时只有摘要
     */
    static Parsed parse(String raw) {
        String text = sanitize(raw);
        if (text.isBlank()) {
            return new Parsed(EMPTY_SUMMARY, List.of(), List.of());
        }
        Map<String, StringBuilder> buckets = new LinkedHashMap<>();
        StringBuilder plain = new StringBuilder();
        String current = null;
        boolean sectioned = false;
        for (String rawLine : text.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            String body = LIST_PREFIX.matcher(line).replaceFirst("").trim();
            String[] section = sectionOf(body);
            if (section != null) {
                sectioned = true;
                current = section[0];
                buckets.computeIfAbsent(current, key -> new StringBuilder());
                append(buckets.get(current), section[1]);
            } else if (current != null) {
                append(buckets.get(current), body);
            } else {
                append(plain, body);
            }
        }
        String summary = firstNonBlank(bucketText(buckets.get(KIND_SUMMARY)), plain.toString());
        if (summary.isBlank() && !sectioned) {
            summary = text;
        }
        summary = clip(summary.replaceAll("\\s+", " ").trim(), SUMMARY_MAX);
        return new Parsed(summary.isBlank() ? EMPTY_SUMMARY : summary,
                items(bucketText(buckets.get(KIND_RISK))),
                items(bucketText(buckets.get(KIND_SUGGESTION))));
    }

    /** 统一裁掉异常类名、链接与内部推理标记，避免泄漏到结构化产物。 */
    private static String sanitize(String raw) {
        String text = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n').replace("**", "");
        text = EXCEPTION.matcher(text).replaceAll("本次分析未完成");
        text = URL.matcher(text).replaceAll("相关链接");
        text = INTERNAL.matcher(text).replaceAll("（内部推理已省略）");
        return text;
    }

    /** 识别「小标题:内容」或 Markdown 标题行；全角冒号按等长替换处理，保证索引可直接回取原文。 */
    private static String[] sectionOf(String line) {
        String probe = line.replace('：', ':');
        int colon = probe.indexOf(':');
        String label = colon > 0 ? probe.substring(0, colon) : probe;
        String kind = kindOf(label);
        if (kind == null) {
            return null;
        }
        return new String[]{kind, colon > 0 ? line.substring(colon + 1).trim() : ""};
    }

    private static String kindOf(String label) {
        String clean = LABEL_NOISE.matcher(label).replaceAll("");
        if (SUMMARY_KEYS.contains(clean)) {
            return KIND_SUMMARY;
        }
        if (RISK_KEYS.contains(clean)) {
            return KIND_RISK;
        }
        if (SUGGESTION_KEYS.contains(clean)) {
            return KIND_SUGGESTION;
        }
        return null;
    }

    private static void append(StringBuilder buffer, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        if (!buffer.isEmpty()) {
            buffer.append('\n');
        }
        buffer.append(text.trim());
    }

    private static String bucketText(StringBuilder buffer) {
        return buffer == null ? "" : buffer.toString();
    }

    /** 按行与分号切条，去重、截断后最多保留 {@link #LIST_MAX} 条。 */
    private static List<String> items(String body) {
        if (body == null || body.isBlank()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String line : body.split("\n")) {
            String cleanedLine = LIST_PREFIX.matcher(line.trim()).replaceFirst("");
            for (String piece : cleanedLine.split("[；;]")) {
                String item = clip(piece.trim(), ITEM_MAX);
                if (item.isBlank() || !seen.add(item)) {
                    continue;
                }
                result.add(item);
                if (result.size() >= LIST_MAX) {
                    return List.copyOf(result);
                }
            }
        }
        return List.copyOf(result);
    }

    private static String firstNonBlank(String primary, String fallback) {
        return primary == null || primary.isBlank() ? (fallback == null ? "" : fallback) : primary;
    }

    private static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
