package com.nxch.agent.app.controller;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueIntent;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.runtime.rdmp.PendingTurn;
import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 一轮对话的共享编排：同步 `/chat` 与流式 `/chat/stream` 共用会话恢复、工具上下文、
 * 槽位交换、会话/历史写入、响应组装与任务级幂等，避免两套链路行为漂移。
 */
@Component
@Slf4j
public class ChatTurnOrchestrator {

    private final AgentRuntime agentRuntime;
    private final SessionStore sessionStore;
    private final AgentProperties properties;
    private final ConversationHistoryStore history;
    private final ConcurrentHashMap<String, CachedTurn> completed = new ConcurrentHashMap<>();

    public ChatTurnOrchestrator(AgentRuntime agentRuntime, SessionStore sessionStore,
                                AgentProperties properties, ConversationHistoryStore history) {
        this.agentRuntime = agentRuntime;
        this.sessionStore = sessionStore;
        this.properties = properties;
        this.history = history;
    }

    /** 一轮已准备好的上下文；idempotencyKey 为 null 表示本次不做幂等复用。 */
    public record PreparedTurn(
            ChatRequest request,
            ToolContext context,
            AgentRequest agentRequest,
            DialogueExchange exchange,
            SessionData session,
            String traceId,
            String taskId,
            String userId,
            String idempotencyKey
    ) {
    }

    private record CachedTurn(ChatResponse response, Instant expiresAt) {
        boolean valid() {
            return Instant.now().isBefore(expiresAt);
        }
    }

    public PreparedTurn prepare(ChatRequest request, boolean idempotent) {
        String traceId = TraceContext.traceIdOr("-");
        String taskId = TraceContext.taskId().orElse("-");
        String userId = TraceContext.userId().orElse("anonymous");

        ToolContext context = new ToolContext(
                userId, "nxch", List.of("operator"),
                properties.env(), request.sessionId(), taskId, traceId);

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
                DialogueSlots.fromJson(session.attributes().get(DialogueSlots.SESSION_ATTRIBUTE)),
                DialogueIntent.fromJson(session.attributes().get(DialogueIntent.SESSION_ATTRIBUTE)),
                PendingTurn.fromJson(session.attributes().get(PendingTurn.SESSION_ATTRIBUTE)));
        AgentRequest agentRequest = new AgentRequest(
                request.sessionId(), request.input(), request.allowedTools(),
                Map.of(DialogueExchange.VARIABLE_KEY, exchange), maxRounds);

        String key = idempotent && !"-".equals(taskId)
                ? userId + "|" + request.sessionId() + "|" + taskId
                : null;
        return new PreparedTurn(request, context, agentRequest, exchange, session,
                traceId, taskId, userId, key);
    }

    /** 命中显式 X-Task-Id 的已完成任务时直接返回既有结果，不重复执行运行时与写入。 */
    public ChatResponse cached(PreparedTurn turn) {
        if (turn.idempotencyKey() == null) {
            return null;
        }
        CachedTurn cached = completed.get(turn.idempotencyKey());
        if (cached == null) {
            return null;
        }
        if (!cached.valid()) {
            completed.remove(turn.idempotencyKey(), cached);
            return null;
        }
        log.info("命中对话任务幂等缓存 taskId={} sessionId={}", turn.taskId(), turn.request().sessionId());
        return cached.response();
    }

    public AgentReply streamReply(PreparedTurn turn, Consumer<ThinkingEvent> progress) {
        return agentRuntime.invokeStream(turn.agentRequest(), turn.context(), progress);
    }

    public ChatResponse invokeSync(ChatRequest request, boolean idempotent) {
        PreparedTurn turn = prepare(request, idempotent);
        ChatResponse cached = cached(turn);
        if (cached != null) {
            return cached;
        }
        return finish(turn, agentRuntime.invoke(turn.agentRequest(), turn.context()));
    }

    public ChatResponse finish(PreparedTurn turn, AgentReply reply) {
        SessionData session = turn.session()
                .withAttribute(DialogueSlots.SESSION_ATTRIBUTE, turn.exchange().slots().toJson())
                .withAttribute(DialogueIntent.SESSION_ATTRIBUTE, turn.exchange().intent().toJson());
        if (turn.exchange().pendingTurn() != null) {
            session = session.withAttribute(PendingTurn.SESSION_ATTRIBUTE,
                    turn.exchange().pendingTurn().toJson());
        } else {
            session = session.withoutAttribute(PendingTurn.SESSION_ATTRIBUTE);
        }
        session = session.append(SessionMessage.of("assistant", reply.text()));
        sessionStore.save(session);

        rememberTurn(turn, reply, session);

        ChatResponse response = new ChatResponse(
                turn.request().sessionId(), reply.taskId(), reply.text(), reply.evidence(),
                reply.confidence(), reply.actions(), reply.usage(),
                reply.degraded(), reply.degradeReason(),
                reply.status(), reply.steps(), reply.clarification());
        if (turn.idempotencyKey() != null) {
            long ttlMinutes = properties.session().ttlMinutes();
            completed.put(turn.idempotencyKey(),
                    new CachedTurn(response, Instant.now().plusSeconds(Math.max(1, ttlMinutes) * 60)));
        }
        return response;
    }

    /** 续问恢复：运行时会话已过期时，用历史消息与最后一轮槽位重建会话；失败按空历史继续。 */
    private SessionData restore(String sessionId, String userId) {
        try {
            int maxMessages = properties.dialogue().historyRounds() * 2;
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
    private void rememberTurn(PreparedTurn turn, AgentReply reply, SessionData session) {
        try {
            AssistantSnapshot snapshot = new AssistantSnapshot(reply.text(), reply.status(),
                    reply.confidence(), reply.steps(), reply.evidence(), reply.actions(),
                    reply.clarification(), reply.degraded(), reply.degradeReason());
            String slots = session.attributes().get(DialogueSlots.SESSION_ATTRIBUTE);
            history.appendTurn(turn.userId(), turn.request().sessionId(),
                    new ConversationTurn(System.currentTimeMillis(), turn.request().input(), snapshot, slots));
        } catch (RuntimeException e) {
            log.warn("对话历史写入失败，本轮结果不受影响 traceId={} sessionId={}",
                    turn.traceId(), turn.request().sessionId(), e);
        }
    }
}
