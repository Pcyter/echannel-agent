package com.nxch.agent.runtime.agui;

import com.nxch.agent.core.agui.AguiProtocol;
import com.nxch.agent.core.agui.AguiProtocol.AguiEvent;
import com.nxch.agent.core.agui.AguiProtocol.Resume;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.tool.ToolContext;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
public class AguiRuntimeEndpoint {

    private static final Logger log = LoggerFactory.getLogger(AguiRuntimeEndpoint.class);
    private static final long TIMEOUT_MS = 210_000L;
    private static final List<String> WRITE_TOOLS = List.of(
            "rdmp_requirement_create", "rdmp_requirement_approve");

    private final AgentRuntime runtime;

    public AguiRuntimeEndpoint(AgentRuntime runtime) {
        this.runtime = runtime;
    }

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
                reply = runtime.invokeStream(agentRequest, context, event -> emitThinking(emitter, threadId, runId, event));
            }
            for (AguiEvent event : AguiEventMapper.reply(threadId, runId, reply)) {
                send(emitter, event);
            }
            emitter.complete();
        } catch (Exception e) {
            log.warn("AG-UI 事件流异常 threadId={} traceId={}", threadId, trace, e);
            try {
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
