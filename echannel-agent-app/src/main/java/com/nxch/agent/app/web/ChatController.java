package com.nxch.agent.app.web;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.rdmp.DialogueExchange;
import com.nxch.agent.app.rdmp.DialogueSlots;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ChatController {

    private final AgentRuntime agentRuntime;
    private final SessionStore sessionStore;
    private final AgentProperties properties;

    public ChatController(AgentRuntime agentRuntime, SessionStore sessionStore, AgentProperties properties) {
        this.agentRuntime = agentRuntime;
        this.sessionStore = sessionStore;
        this.properties = properties;
    }

    @PostMapping("/chat")
    public ApiResponse<ChatResponse> chat(@Valid @RequestBody ChatRequest request) {
        String traceId = TraceContext.traceIdOr("-");
        String taskId = TraceContext.taskId().orElse("-");
        String userId = TraceContext.userId().orElse("anonymous");

        ToolContext context = new ToolContext(
                userId, "nxch", List.of("operator"),
                properties.getEnv(), request.sessionId(), taskId, traceId);

        SessionData session = sessionStore.load(request.sessionId())
                .orElseGet(() -> SessionData.empty(request.sessionId()));
        session = session.append(SessionMessage.of("user", request.input()));

        int maxRounds = request.maxRounds() == null
                ? AgentRequest.DEFAULT_MAX_ROUNDS
                : request.maxRounds();
        DialogueExchange exchange = new DialogueExchange(
                DialogueSlots.fromJson(session.attributes().get(DialogueSlots.SESSION_ATTRIBUTE)));
        AgentRequest agentRequest = new AgentRequest(
                request.sessionId(), request.input(), request.allowedTools(),
                Map.of(DialogueExchange.VARIABLE_KEY, exchange), maxRounds);

        AgentReply reply = agentRuntime.invoke(agentRequest, context);

        session = session.withAttribute(DialogueSlots.SESSION_ATTRIBUTE, exchange.slots().toJson())
                .append(SessionMessage.of("assistant", reply.text()));
        sessionStore.save(session);

        ChatResponse response = new ChatResponse(
                request.sessionId(), reply.taskId(), reply.text(), reply.evidence(),
                reply.confidence(), reply.actions(), reply.usage(),
                reply.degraded(), reply.degradeReason(),
                reply.status(), reply.steps(), reply.clarification());

        return ApiResponse.ok(response);
    }
}
