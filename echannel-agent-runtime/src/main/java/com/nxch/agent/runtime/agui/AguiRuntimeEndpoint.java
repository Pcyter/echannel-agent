package com.nxch.agent.runtime.agui;

import com.nxch.agent.core.agui.AguiProtocol;
import com.nxch.agent.core.agui.AguiProtocol.AguiEvent;
import com.nxch.agent.core.agui.AguiProtocol.Resume;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.tool.ToolContext;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 独立问答运行时的 AG-UI 前端事件流。
 *
 * <p>把运行时阶段摘要映射为 {@code RUN_*} / {@code REASONING_MESSAGE_*} /
 * {@code TEXT_MESSAGE_*} / {@code TOOL_CALL_*} / {@code CUSTOM} 帧；
 * 仅推送面向用户的中文摘要，不暴露原始思维链、系统提示词、工具入参原文与内部工具标识。
 * 写操作待确认通过 {@code RUN_FINISHED.outcome.interrupts[]} 呈现，带同一 {@code threadId}
 * 与 {@code resume[]} 恢复，中断前已完成的只读阶段不重跑。</p>
 */
@RestController
@RequestMapping
@Slf4j
@RequiredArgsConstructor
public class AguiRuntimeEndpoint {

    private static final long TIMEOUT_MS = 210_000L;
    private static final List<String> WRITE_TOOLS = List.of(
            "rdmp_requirement_create", "rdmp_requirement_approve");

    private final AgentRuntime runtime;

    /** AG-UI SSE 事件流入口。 */
    @PostMapping(value = "/agui", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestBody(required = false) AguiProtocol.RunRequest request,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestHeader(value = "X-Task-Id", required = false) String taskId,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);

        AguiProtocol.RunRequest run = request == null
                ? new AguiProtocol.RunRequest(null, null, "", List.of(), Map.of())
                : request;
        String threadId = run.threadId() == null || run.threadId().isBlank()
                ? "thread-" + UUID.randomUUID()
                : run.threadId();
        String runId = run.runId() == null || run.runId().isBlank()
                ? "run-" + UUID.randomUUID()
                : run.runId();
        String trace = traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;

        TextStreamer textStreamer = new TextStreamer(emitter, threadId, runId);
        try {
            send(emitter, AguiEvent.of(AguiProtocol.RUN_STARTED, threadId, runId));
            TraceContext.set(trace, taskId, userId);
            String message = run.message() == null ? "" : run.message();
            List<Resume> resume = run.resume() == null ? List.of() : run.resume();
            AgentReply reply;
            if (!resume.isEmpty() && "REJECT".equalsIgnoreCase(resume.get(0).decision())) {
                reply = AgentReply.degraded("agui-" + runId, "已取消本次操作，未写入任何数据", "用户驳回");
            } else {
                List<String> allowed = resume.isEmpty() ? List.of() : WRITE_TOOLS;
                AgentRequest agentRequest = new AgentRequest(
                        threadId, message, allowed, Map.of("traceId", trace), AgentRequest.DEFAULT_MAX_ROUNDS);
                ToolContext context = new ToolContext(
                        userId == null || userId.isBlank() ? "anonymous" : userId,
                        "nxch", List.of(), "local", threadId,
                        taskId == null || taskId.isBlank() ? runId : taskId, trace);
                reply = runtime.invokeStream(agentRequest, context,
                        event -> emitThinking(emitter, threadId, runId, event), textStreamer);
            }
            // 流式增量与终态正文一致时不再重复发送整段；降级/不一致或无增量时由终态帧完整送达
            boolean consistent = textStreamer.matches(reply.text());
            textStreamer.close();
            for (AguiEvent event : AguiEventMapper.reply(threadId, runId, reply, consistent)) {
                send(emitter, event);
            }
            emitter.complete();
        } catch (Exception e) {
            log.warn("AG-UI 事件流异常 threadId={} traceId={}", threadId, trace, e);
            try {
                textStreamer.close();
                send(emitter, AguiEventMapper.error(threadId, runId, trace));
                emitter.complete();
            } catch (IOException ignored) {
                emitter.completeWithError(e);
            }
        } finally {
            TraceContext.clear();
        }
        return emitter;
    }

    /**
     * 正文增量推送器：首个片段前发 TEXT_MESSAGE_START，片段逐个发 TEXT_MESSAGE_CONTENT，结束时 END；
     * {@link #reset()} 结束旧 messageId 并在下一片段开启新 messageId，用于丢弃工具轮过渡文本。
     */
    private final class TextStreamer implements AnswerStream {

        private final SseEmitter emitter;
        private final String threadId;
        private final String runId;
        private final StringBuilder buffer = new StringBuilder();
        private int messageSeq;
        private String activeMessageId;

        private TextStreamer(SseEmitter emitter, String threadId, String runId) {
            this.emitter = emitter;
            this.threadId = threadId;
            this.runId = runId;
        }

        @Override
        public void delta(String text) {
            if (text == null || text.isEmpty()) {
                return;
            }
            try {
                if (activeMessageId == null) {
                    messageSeq++;
                    activeMessageId = messageSeq == 1 ? "msg-" + runId : "msg-" + runId + "-" + messageSeq;
                    buffer.setLength(0);
                    send(emitter, AguiEventMapper.textStart(threadId, runId, activeMessageId));
                }
                buffer.append(text);
                send(emitter, AguiEventMapper.textDelta(threadId, runId, activeMessageId, text));
            } catch (IOException e) {
                log.debug("AG-UI 客户端已断开，停止推送正文增量 threadId={}", threadId);
            }
        }

        @Override
        public void reset() {
            close();
            buffer.setLength(0);
        }

        /** 当前已流出的正文是否与最终回复完全一致（一致则终态不再重复整段）。 */
        boolean matches(String finalText) {
            return activeMessageId != null && buffer.toString().equals(finalText == null ? "" : finalText);
        }

        void close() {
            if (activeMessageId == null) {
                return;
            }
            try {
                send(emitter, AguiEventMapper.textEnd(threadId, runId, activeMessageId));
            } catch (IOException e) {
                log.debug("AG-UI 客户端已断开，正文结束帧未送达 threadId={}", threadId);
            }
            activeMessageId = null;
        }
    }

    /** 把阶段事件映射为面向用户的中文摘要帧，不携带增量原文。 */
    private void emitThinking(SseEmitter emitter, String threadId, String runId, ThinkingEvent event) {
        try {
            for (AguiEvent frame : AguiEventMapper.thinking(threadId, runId, event)) {
                send(emitter, frame);
            }
        } catch (IOException e) {
            log.debug("AG-UI 客户端已断开，停止推送阶段帧 threadId={}", threadId);
        }
    }

    static boolean hasInterrupt(AgentReply reply) {
        return AguiEventMapper.hasInterrupt(reply);
    }

    private static void send(SseEmitter emitter, AguiEvent event) throws IOException {
        emitter.send(SseEmitter.event().name(event.type()).data(event));
    }
}
