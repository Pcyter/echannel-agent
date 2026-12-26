package com.nxch.agent.app.controller;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.TraceIdFilter;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.session.SessionStore;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 同步对话入口（前缀 {@code /api/v1}，端点 {@code POST /api/v1/chat}）。
 *
 * <p>与 {@link ChatStreamController} 共用 {@link ChatTurnOrchestrator}，一次请求返回一个
 * {@link ApiResponse} 信封；流式阶段事件由流式入口负责。本类只做幂等头读取与入口结果留痕，
 * 会话、授权、历史读写与模型调用由编排器及其下游处理。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Slf4j
public class ChatController {

    private final ChatTurnOrchestrator orchestrator;

    @Autowired
    public ChatController(ChatTurnOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    /**
     * 供测试直接构造，保持既有契约不变：内部组装默认 {@link ChatTurnOrchestrator}。
     */
    public ChatController(AgentRuntime agentRuntime, SessionStore sessionStore,
                          AgentProperties properties, ConversationHistoryStore history) {
        this(new ChatTurnOrchestrator(agentRuntime, sessionStore, properties, history));
    }

    /**
     * POST {@code /api/v1/chat}：同步执行一轮对话。
     * 前置条件：请求体含会话标识与用户输入，通过 Bean 校验；可选请求头 {@code X-Task-Id}
     * 非空时启用任务级幂等回放。返回 {@code code=0} 与 {@link ChatResponse}（含状态、降级标记、澄清项）；
     * 模型或权限失败由编排器降级为可读文案，参数/授权异常由全局异常处理器映射为 4xx。
     */
    @PostMapping("/chat")
    public ApiResponse<ChatResponse> chat(
            @Valid @RequestBody ChatRequest request,
            @RequestHeader(value = TraceIdFilter.TASK_HEADER, required = false) String explicitTaskId) {
        boolean idempotent = explicitTaskId != null && !explicitTaskId.isBlank();
        long start = System.nanoTime();
        ChatResponse response = orchestrator.invokeSync(request, idempotent);
        log.info("chat.sync traceId={} sessionId={} taskId={} idempotent={} status={} degraded={} costMs={}",
                TraceContext.traceIdOr("-"), response.sessionId(), response.taskId(), idempotent,
                response.status(), response.degraded(), (System.nanoTime() - start) / 1_000_000L);
        return ApiResponse.ok(response);
    }

    /**
     * 供测试直接调用（无显式任务头，不启用幂等），契约与 HTTP 入口一致。
     */
    public ApiResponse<ChatResponse> chat(ChatRequest request) {
        return ApiResponse.ok(orchestrator.invokeSync(request, false));
    }
}
