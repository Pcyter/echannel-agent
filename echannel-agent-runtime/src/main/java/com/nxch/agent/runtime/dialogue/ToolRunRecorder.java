package com.nxch.agent.runtime.dialogue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 一次请求内的工具执行记录，供运行时把「执行了什么、拿到什么、被拒了什么」翻成用户文案。
 *
 * <p>为什么要单独记：AgentScope 的 agent 自己持有循环，运行时拿不到工具返回值；
 * 只在包装器里记一份，既让文案层有据可依，也让「同一次请求里同一个写操作只执行一次」成为可能。</p>
 */
public final class ToolRunRecorder {

    /** 一次工具调用的结果。summary 为给用户看的摘要，error 时是可读原因。 */
    public record Run(String tool, Map<String, Object> arguments, boolean ok, String summary) {
        public Run {
            arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        }

        /** 工具返回的业务数据键（如 reqCodes/id），供实体解析与槽位回填使用。 */
        public boolean mentions(String text) {
            return summary != null && text != null && summary.contains(text);
        }
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<String> denied = new ArrayList<>();
    private final Map<String, Run> executed = new LinkedHashMap<>();
    private final List<Map<String, Object>> resultData = new ArrayList<>();
    private boolean lastResultTruncated;

    /** 成功执行：同一次请求内相同入参只真正执行一次，后续命中返回首次结果。 */
    public Optional<Run> previous(String tool, Map<String, Object> arguments) {
        return Optional.ofNullable(executed.get(key(tool, arguments)));
    }

    public void recordOk(String tool, Map<String, Object> arguments, String summary) {
        Run run = new Run(tool, arguments, true, summary);
        runs.add(run);
        executed.putIfAbsent(key(tool, arguments), run);
    }

    /** 记录成功执行的业务数据（供实体解析从工具结果中取标识）。 */
    public void recordData(Map<String, Object> data) {
        recordData(data, false);
    }

    /** 记录成功执行的业务数据与是否因长度上限被截断。 */
    public void recordData(Map<String, Object> data, boolean truncated) {
        if (data != null) {
            resultData.add(data);
            lastResultTruncated = truncated;
        }
    }

    /** 本请求内全部工具返回的业务数据。 */
    public List<Map<String, Object>> resultData() {
        return List.copyOf(resultData);
    }

    /** 最近一次业务数据是否因长度上限被截断。 */
    public boolean lastResultTruncated() {
        return lastResultTruncated;
    }

    /** 最近一次成功写操作（approve/reject/create）；无则 empty。 */
    public Optional<Run> lastWrite() {
        return runs.stream()
                .filter(r -> r.ok() && isWriteTool(r.tool()))
                .reduce((a, b) -> b);
    }

    /** 本轮是否尝试过写操作（含被授权拒绝或执行失败）：降级重放前据此决定是否先只读核对。 */
    public boolean anyWriteAttempted() {
        return runs.stream().anyMatch(r -> isWriteTool(r.tool()))
                || denied.stream().anyMatch(ToolRunRecorder::isWriteTool);
    }

    private static boolean isWriteTool(String tool) {
        return tool != null && (tool.endsWith("_approve") || tool.endsWith("_reject") || tool.endsWith("_create"));
    }

    public void recordError(String tool, Map<String, Object> arguments, String summary) {
        runs.add(new Run(tool, arguments, false, summary));
    }

    public void recordDenied(String tool) {
        denied.add(tool);
    }

    public List<Run> runs() {
        return List.copyOf(runs);
    }

    public List<String> deniedTools() {
        return List.copyOf(denied);
    }

    public boolean anyDenied() {
        return !denied.isEmpty();
    }

    public Optional<Run> last() {
        return runs.isEmpty() ? Optional.empty() : Optional.of(runs.get(runs.size() - 1));
    }

    private static String key(String tool, Map<String, Object> arguments) {
        return tool + "|" + arguments;
    }
}
