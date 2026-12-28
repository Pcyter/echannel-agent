package com.nxch.agent.app.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.app.dto.ChatResponse;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.TraceIdFilter;
import com.nxch.agent.runtime.dialogue.UserFacingText;
import com.nxch.agent.common.trace.TraceContext;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * 流式对话入口：把运行时阶段事件以 SSE 逐帧推给前端，最终结果单独一帧。
 *
 * <p>与 {@link ChatController} 共用 {@link ChatTurnOrchestrator}；所有业务降级仍由
 * {@code result} 帧承载，只有传输或未预期异常才发 {@code error} 帧。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatStreamController {

    private static final long HEARTBEAT_SECONDS = 15L;
    private static final ScheduledExecutorService HEARTBEAT =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "chat-sse-heartbeat");
                thread.setDaemon(true);
                return thread;
            });

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ChatTurnOrchestrator orchestrator;
    private final AgentProperties properties;
    private final Executor executor;
    private final Function<Long, SseEmitter> emitterFactory;

    /** 生产构造器：执行器取虚拟线程、emitter 取 SSE 默认实现，二者不是容器 bean。 */
    @Autowired
    public ChatStreamController(ChatTurnOrchestrator orchestrator, AgentProperties properties) {
        this(orchestrator, properties, Thread.ofVirtual()::start, SseEmitter::new);
    }

    /**
     * POST {@code /api/v1/chat/stream}：以 SSE 流式执行一轮对话。
     * 前置条件：请求体通过 Bean 校验；可选请求头 {@code X-Task-Id} 非空时启用任务级幂等回放。
     * 响应为 {@code text/event-stream}：阶段事件走 {@code thinking} 帧、最终结果走 {@code result} 帧
     * （与 {@code POST /api/v1/chat} 同构），仅传输或未预期异常才发 {@code error} 帧；
     * 业务降级仍由 {@code result} 帧承载。每 15 秒发送心跳注释，客户端断开或超时后心跳自动取消。
     *
     * <p><b>链路位置 [1]</b>（编号与其它跳转点互引）。来源：浏览器经网关进来的 POST，本方法不做
     * 任何业务判断。去向：只把请求交给 {@link ChatTurnOrchestrator#prepare} 与
     * {@link ChatTurnOrchestrator#streamReply}，自身不选工具、不碰数据面。正常信号：日志
     * {@code chat.stream traceId=… taskId=… cached=}、每 15 秒一帧心跳注释、最后一个 {@code result}
     * 帧。失败分界：只有传输或未预期异常才发 {@code error} 帧；业务降级（模型截断、写授权被拒）
     * 仍走 {@code result}，因此「看到 error 帧」等价于「不是业务层的问题」。
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody ChatRequest request,
                             @RequestHeader(value = TraceIdFilter.TASK_HEADER, required = false) String explicitTaskId,
                             HttpServletResponse response) {
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");

        long timeoutMs = (properties.dialogue().effectiveTimeoutSeconds() + 30L) * 1000L;
        SseEmitter emitter = emitterFactory.apply(timeoutMs);
        //TODO  恢复会话 → 拼装本轮请求 → 计算幂等键
        ChatTurnOrchestrator.PreparedTurn turn = orchestrator.prepare(request,
                explicitTaskId != null && !explicitTaskId.isBlank());

        ChatResponse cached = orchestrator.cached(turn);
        log.info("chat.stream traceId={} taskId={} cached={}", turn.traceId(), turn.taskId(), cached != null);
        if (cached != null) {
            send(emitter, "result", cached);
            emitter.complete();
            return emitter;
        }

        String traceId = turn.traceId();
        String taskId = turn.taskId();
        String userId = turn.userId();
        ScheduledFuture<?> heartbeat = HEARTBEAT.scheduleAtFixedRate(() -> {
            try {
                emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException | IllegalStateException ignored) {
                // 客户端已断开或 emitter 已结束：心跳任务会在 finally 中取消
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);

        emitter.onCompletion(() -> heartbeat.cancel(false));
        emitter.onTimeout(() -> heartbeat.cancel(false));
        emitter.onError(e -> heartbeat.cancel(false));

        executor.execute(() -> {
            TraceContext.set(traceId, taskId, userId);
            try {
                //TODO 纯转发=>流式入口：在推理进行中逐条回调用户可见阶段进展，默认回退为阻塞调用
                ChatResponse result = orchestrator.finish(turn, orchestrator.streamReply(turn, event -> send(emitter, "thinking", event)));
                send(emitter, "result", result);
                emitter.complete();
            } catch (Throwable e) {
                log.warn("流式对话异常 traceId={} taskId={}", traceId, taskId, e);
                String message = UserFacingText.reason("模型通道异常：" + rootMessage(e), traceId);
                try {
                    send(emitter, "error", Map.of("message", message, "traceId", traceId));
                    emitter.complete();
                } catch (RuntimeException ignored) {
                    // 连接已不可写，交由框架清理
                }
            } finally {
                heartbeat.cancel(false);
                TraceContext.clear();
            }
        });
        return emitter;
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(MAPPER.writeValueAsString(data)));
        } catch (IOException | IllegalStateException e) {
            throw new IllegalStateException("SSE 帧写入失败", e);
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        String last = e.getMessage();
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
            if (cur.getMessage() != null) {
                last = cur.getMessage();
            }
        }
        return last == null ? e.getClass().getSimpleName() : last;
    }
}
