package com.nxch.agent.core.agui;

import java.util.List;
import java.util.Map;

/**
 * AG-UI 协议事件帧的最小共享契约。
 *
 * <p>只承载面向用户可理解的中文摘要与恢复字段，不暴露原始思维链、系统提示词、
 * 工具入参原文与内部工具标识。</p>
 */
public final class AguiProtocol {

    public static final String RUN_STARTED = "RUN_STARTED";
    public static final String RUN_FINISHED = "RUN_FINISHED";
    public static final String RUN_ERROR = "RUN_ERROR";
    public static final String REASONING_MESSAGE_START = "REASONING_MESSAGE_START";
    public static final String REASONING_MESSAGE_CONTENT = "REASONING_MESSAGE_CONTENT";
    public static final String REASONING_MESSAGE_END = "REASONING_MESSAGE_END";
    public static final String TEXT_MESSAGE_START = "TEXT_MESSAGE_START";
    public static final String TEXT_MESSAGE_CONTENT = "TEXT_MESSAGE_CONTENT";
    public static final String TEXT_MESSAGE_END = "TEXT_MESSAGE_END";
    public static final String TOOL_CALL_START = "TOOL_CALL_START";
    public static final String TOOL_CALL_END = "TOOL_CALL_END";
    public static final String CUSTOM = "CUSTOM";

    /** AG-UI 事件帧。 */
    public record AguiEvent(
            String type,
            String threadId,
            String runId,
            String messageId,
            String delta,
            String name,
            Map<String, Object> value,
            Map<String, Object> outcome) {

        public static AguiEvent of(String type, String threadId, String runId) {
            return new AguiEvent(type, threadId, runId, null, null, null, null, null);
        }

        public static AguiEvent text(String type, String threadId, String runId,
                                     String messageId, String delta) {
            return new AguiEvent(type, threadId, runId, messageId, delta, null, null, null);
        }

        public static AguiEvent custom(String threadId, String runId, String name,
                                       Map<String, Object> value) {
            return new AguiEvent(CUSTOM, threadId, runId, null, null, name, value, null);
        }

        public static AguiEvent finished(String threadId, String runId,
                                         Map<String, Object> outcome) {
            return new AguiEvent(RUN_FINISHED, threadId, runId, null, null, null, null, outcome);
        }
    }

    /** 待人工确认的中断项，对应 RUN_FINISHED.outcome.interrupts[]。 */
    public record Interrupt(String interruptId, String phase, String prompt, List<String> options) {
    }

    /** AG-UI 恢复指令。 */
    public record Resume(String interruptId, String decision, String opinion) {
    }

    /** AG-UI 运行请求。 */
    public record RunRequest(String threadId, String runId, String message,
                             List<Resume> resume, Map<String, Object> value) {
    }

    private AguiProtocol() {
    }
}
