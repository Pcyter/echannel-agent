package com.nxch.agent.app.web;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.rdmp.DialogueExchange;
import com.nxch.agent.app.rdmp.DialogueSlots;
import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final AgentRuntime agentRuntime;
    private final SessionStore sessionStore;
    private final AgentProperties properties;
    private final ConversationHistoryStore history;

    public ChatController(AgentRuntime agentRuntime, SessionStore sessionStore,
                          AgentProperties properties, ConversationHistoryStore history) {
        this.agentRuntime = agentRuntime;
        this.sessionStore = sessionStore;
        this.properties = properties;
        this.history = history;
    }

    @PostMapping("/chat")
    public ApiResponse<ChatResponse> chat(@Valid @RequestBody ChatRequest request) {
        String traceId = TraceContext.traceIdOr("-");
        String taskId = TraceContext.taskId().orElse("-");
        String userId = TraceContext.userId().orElse("anonymous");

        ToolContext context = new ToolContext(
                userId, "nxch", List.of("operator"),
                properties.getEnv(), request.sessionId(), taskId, traceId);

        SessionData session = sessionStore.load(request.sessionId()).orElse(null);
        if (session == null || session.messages().isEmpty()) {
            SessionData restored = restore(request.sessionId(), userId);
            if (restored != null) {
                sessionStore.save(restored);
                session = restored;
            }
        }
        if (session == null) {
            session = SessionData.empty(request.sessionId());
        }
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

        rememberTurn(userId, request.sessionId(), request.input(), reply, session, traceId);

        ChatResponse response = new ChatResponse(
                request.sessionId(), reply.taskId(), reply.text(), reply.evidence(),
                reply.confidence(), reply.actions(), reply.usage(),
                reply.degraded(), reply.degradeReason(),
                reply.status(), reply.steps(), reply.clarification());

        return ApiResponse.ok(response);
    }

    /** 续问恢复：运行时会话已过期时，用历史消息与最后一轮槽位重建会话；失败按空历史继续。 */
    private SessionData restore(String sessionId, String userId) {
        try {
            int maxMessages = properties.getDialogue().getHistoryRounds() * 2;
            List<SessionMessage> messages = history.recentMessages(userId, sessionId, maxMessages);
            if (messages.isEmpty()) {
                return null;
            }
            Map<String, String> attributes = history.recentSlots(userId, sessionId)
                    .<Map<String, String>>map(slots -> Map.of(DialogueSlots.SESSION_ATTRIBUTE, slots))
                    .orElse(Map.of());
            Instant now = Instant.now();
            return new SessionData(sessionId, messages, attributes, now, now);
        } catch (RuntimeException e) {
            log.warn("历史上下文恢复失败，按空历史继续 sessionId={}", sessionId, e);
            return null;
        }
    }

    /** 历史写入是附加能力：失败只告警，不改变本轮对话结果。 */
    private void rememberTurn(String userId, String sessionId, String input, AgentReply reply,
                              SessionData session, String traceId) {
        try {
            AssistantSnapshot snapshot = new AssistantSnapshot(reply.text(), reply.status(),
                    reply.confidence(), reply.steps(), reply.evidence(), reply.actions(),
                    reply.clarification(), reply.degraded(), reply.degradeReason());
            String slots = session.attributes().get(DialogueSlots.SESSION_ATTRIBUTE);
            history.appendTurn(userId, sessionId,
                    new ConversationTurn(System.currentTimeMillis(), input, snapshot, slots));
        } catch (RuntimeException e) {
            log.warn("对话历史写入失败，本轮结果不受影响 traceId={} sessionId={}", traceId, sessionId, e);
        }
    }
}
