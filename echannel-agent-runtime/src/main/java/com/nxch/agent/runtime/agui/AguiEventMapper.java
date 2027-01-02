package com.nxch.agent.runtime.agui;

import com.nxch.agent.core.agui.AguiProtocol;
import com.nxch.agent.core.agui.AguiProtocol.AguiEvent;
import com.nxch.agent.core.agui.AguiProtocol.Interrupt;
import com.nxch.agent.core.agui.AguiProtocol.Resume;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.runtime.TurnStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AG-UI 事件帧映射：只产出面向用户的中文摘要，不携带原始思维链、
 * 系统提示词、工具入参原文与内部工具标识。
 */
public final class AguiEventMapper {

    /** 阶段事件映射为 REASONING_MESSAGE_* 与 CUSTOM 帧。 */
    public static List<AguiEvent> thinking(String threadId, String runId, ThinkingEvent event) {
        String messageId = "reasoning-" + event.seq();
        return List.of(
                AguiEvent.text(AguiProtocol.REASONING_MESSAGE_START, threadId, runId, messageId, null),
                AguiEvent.text(AguiProtocol.REASONING_MESSAGE_CONTENT, threadId, runId, messageId,
                        event.summary()),
                AguiEvent.text(AguiProtocol.REASONING_MESSAGE_END, threadId, runId, messageId, null),
                AguiEvent.custom(threadId, runId, "phase",
                        Map.of("phase", event.phase(), "seq", event.seq())));
    }

    /** 正文消息开始帧。 */
    public static AguiEvent textStart(String threadId, String runId, String messageId) {
        return AguiEvent.text(AguiProtocol.TEXT_MESSAGE_START, threadId, runId, messageId, null);
    }

    /** 正文增量帧：同一 messageId 下可多次发送。 */
    public static AguiEvent textDelta(String threadId, String runId, String messageId, String delta) {
        return AguiEvent.text(AguiProtocol.TEXT_MESSAGE_CONTENT, threadId, runId, messageId, delta);
    }

    /** 正文消息结束帧。 */
    public static AguiEvent textEnd(String threadId, String runId, String messageId) {
        return AguiEvent.text(AguiProtocol.TEXT_MESSAGE_END, threadId, runId, messageId, null);
    }

    /**
     * 回复映射为 TOOL_CALL_* / TEXT_MESSAGE_* / RUN_FINISHED 帧。
     * {@code textAlreadyStreamed} 为 true 时不再重复发送整段正文，只补齐工具占位与终态。
     */
    public static List<AguiEvent> reply(String threadId, String runId, AgentReply reply,
                                        boolean textAlreadyStreamed) {
        List<AguiEvent> events = new ArrayList<>();
        String messageId = "msg-" + runId;
        events.add(AguiEvent.text(AguiProtocol.TOOL_CALL_START, threadId, runId, messageId, null));
        events.add(AguiEvent.text(AguiProtocol.TOOL_CALL_END, threadId, runId, messageId, null));

        if (!textAlreadyStreamed) {
            String text = reply.text() == null ? "" : reply.text();
            events.add(textStart(threadId, runId, messageId));
            events.add(textDelta(threadId, runId, messageId, text));
            events.add(textEnd(threadId, runId, messageId));
        }
        events.add(finish(threadId, runId, reply));
        return List.copyOf(events);
    }

    /** 回复映射为 TOOL_CALL_* / TEXT_MESSAGE_* / RUN_FINISHED 帧（整段正文单帧送达）。 */
    public static List<AguiEvent> reply(String threadId, String runId, AgentReply reply) {
        return reply(threadId, runId, reply, false);
    }

    /** 终态 RUN_FINISHED 帧（含中断信息）。 */
    public static AguiEvent finish(String threadId, String runId, AgentReply reply) {
        String text = reply.text() == null ? "" : reply.text();
        boolean interrupted = hasInterrupt(reply);
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("status", interrupted ? "interrupted"
                : reply.degraded() ? "failed" : "completed");
        outcome.put("traceId", TraceContext.traceId().orElse(""));
        if (interrupted) {
            String interruptId = threadId + "-write-confirm";
            outcome.put("interrupts", List.of(new Interrupt(
                    interruptId, "confirm_write", text, List.of("APPROVE", "REJECT"))));
            outcome.put("resume", List.of(new Resume(interruptId, "", "")));
        } else {
            outcome.put("interrupts", List.of());
        }
        if (reply.memoryChanges() != null && !reply.memoryChanges().isEmpty()) {
            outcome.put("memoryChanges", reply.memoryChanges());
        }
        return AguiEvent.finished(threadId, runId, outcome);
    }

    /** 是否需要前端呈现写操作确认中断。 */
    public static boolean hasInterrupt(AgentReply reply) {
        if (reply == null) {
            return false;
        }
        String reason = reply.degradeReason();
        if (reason != null && reason.contains("授权")) {
            return true;
        }
        return reply.status() == TurnStatus.NEEDS_CLARIFICATION
                && reply.clarification() != null
                && reply.clarification().prompt() != null
                && reply.clarification().prompt().contains("授权");
    }

    /** 运行失败的 AG-UI 错误帧。 */
    public static AguiEvent error(String threadId, String runId, String traceId) {
        return new AguiEvent(AguiProtocol.RUN_ERROR, threadId, runId, null,
                "问答服务暂不可用，请稍后重试", null, null, Map.of("traceId", traceId));
    }

    private AguiEventMapper() {
    }
}
