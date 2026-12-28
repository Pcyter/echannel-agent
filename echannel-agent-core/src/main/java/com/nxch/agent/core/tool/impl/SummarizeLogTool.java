package com.nxch.agent.core.tool.impl;

import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 日志摘要工具。只做本地统计与聚类，不接任何外部系统，用于验证工具契约。
 */
@Component
public class SummarizeLogTool implements AgentTool<SummarizeLogTool.Input, ToolResult> {

    private static final Pattern LEVEL = Pattern.compile("\\b(ERROR|WARN|INFO)\\b");
    private static final Pattern EXCEPTION =
            Pattern.compile("([A-Za-z_$][\\w$]*?(?:Exception|Error))");
    private static final Pattern TIMESTAMP =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}");

    public record Input(String logText, int topN) {
    }

    @Override
    public String name() {
        return "summarize_log";
    }

    @Override
    public String description() {
        return "对一段日志文本做本地摘要：统计行数与 ERROR/WARN 数量，提取异常类 TopN 与时间范围。"
                + "只适用于已脱敏的纯文本日志；不要用于查询生产系统，也不要传入含密钥的原文。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.READ_ONLY;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) {
        String text = input == null || input.logText() == null ? "" : input.logText();
        int topN = input == null || input.topN() <= 0 ? 5 : Math.min(input.topN(), 20);

        String[] lines = text.isEmpty() ? new String[0] : text.split("\\R");
        int errorCount = 0;
        int warnCount = 0;
        for (String line : lines) {
            Matcher m = LEVEL.matcher(line);
            if (m.find()) {
                if ("ERROR".equals(m.group(1))) {
                    errorCount++;
                } else if ("WARN".equals(m.group(1))) {
                    warnCount++;
                }
            }
        }

        Map<String, Long> exceptionCounts = new LinkedHashMap<>();
        Matcher em = EXCEPTION.matcher(text);
        while (em.find()) {
            exceptionCounts.merge(em.group(1), 1L, Long::sum);
        }
        List<Map<String, Object>> topExceptions = exceptionCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(topN)
                .map(e -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("type", e.getKey());
                    item.put("count", e.getValue());
                    return item;
                })
                .collect(Collectors.toList());

        List<String> timestamps = new ArrayList<>();
        Matcher tm = TIMESTAMP.matcher(text);
        while (tm.find()) {
            timestamps.add(tm.group());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("lineCount", lines.length);
        data.put("errorCount", errorCount);
        data.put("warnCount", warnCount);
        data.put("topExceptions", topExceptions);
        data.put("firstTs", timestamps.isEmpty() ? "" : timestamps.get(0));
        data.put("lastTs", timestamps.isEmpty() ? "" : timestamps.get(timestamps.size() - 1));

        String summary = "共 %d 行，ERROR %d，WARN %d，异常类型 %d 种"
                .formatted(lines.length, errorCount, warnCount, exceptionCounts.size());

        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }
}
