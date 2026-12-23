package com.nxch.agent.app.dialogue;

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
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<String> denied = new ArrayList<>();
    private final Map<String, Run> executed = new LinkedHashMap<>();

    /** 成功执行：同一次请求内相同入参只真正执行一次，后续命中返回首次结果。 */
    public Optional<Run> previous(String tool, Map<String, Object> arguments) {
        return Optional.ofNullable(executed.get(key(tool, arguments)));
    }

    public void recordOk(String tool, Map<String, Object> arguments, String summary) {
        Run run = new Run(tool, arguments, true, summary);
        runs.add(run);
        executed.putIfAbsent(key(tool, arguments), run);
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

    /** 最近一次成功执行的工具名（写操作优先判断用）。 */
    public Optional<Run> lastOk() {
        for (int i = runs.size() - 1; i >= 0; i--) {
            if (runs.get(i).ok()) {
                return Optional.of(runs.get(i));
            }
        }
        return Optional.empty();
    }

    public Optional<Run> last() {
        return runs.isEmpty() ? Optional.empty() : Optional.of(runs.get(runs.size() - 1));
    }

    private static String key(String tool, Map<String, Object> arguments) {
        return tool + "|" + arguments;
    }
}
