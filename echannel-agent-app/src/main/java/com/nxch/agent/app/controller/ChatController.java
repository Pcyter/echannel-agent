package com.nxch.agent.app.controller;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.TraceIdFilter;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.session.SessionStore;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 同步对话入口；与流式入口共用 {@link ChatTurnOrchestrator}。 */
@RestController
@RequestMapping("/api/v1")
public class ChatController {

    private final ChatTurnOrchestrator orchestrator;

    @Autowired
    public ChatController(ChatTurnOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    /** 供测试直接构造，保持既有契约不变。 */
    public ChatController(AgentRuntime agentRuntime, SessionStore sessionStore,
                          AgentProperties properties, ConversationHistoryStore history) {
        this(new ChatTurnOrchestrator(agentRuntime, sessionStore, properties, history));
    }

    @PostMapping("/chat")
    public ApiResponse<ChatResponse> chat(
            @Valid @RequestBody ChatRequest request,
            @RequestHeader(value = TraceIdFilter.TASK_HEADER, required = false) String explicitTaskId) {
        boolean idempotent = explicitTaskId != null && !explicitTaskId.isBlank();
        return ApiResponse.ok(orchestrator.invokeSync(request, idempotent));
    }

    /** 供测试直接调用（无显式任务头，不启用幂等）。 */
    public ApiResponse<ChatResponse> chat(ChatRequest request) {
        return ApiResponse.ok(orchestrator.invokeSync(request, false));
    }
}
