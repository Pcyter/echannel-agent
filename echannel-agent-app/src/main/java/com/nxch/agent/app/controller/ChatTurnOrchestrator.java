package com.nxch.agent.app.controller;

import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.app.dto.ChatResponse;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueIntent;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.runtime.rdmp.PendingTurn;
import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DenialReason;
import com.nxch.agent.core.guard.GateDecision;
import com.nxch.agent.core.guard.Gatekeeper;
import com.nxch.agent.core.guard.Masker;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.InterjectionState;
import com.nxch.agent.core.runtime.InterjectionUpdate;
import com.nxch.agent.core.runtime.TurnControl;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * 一轮对话的共享编排：同步 `/chat` 与流式 `/chat/stream` 共用会话恢复、工具上下文、
 * 槽位交换、会话/历史写入、响应组装与任务级幂等，避免两套链路行为漂移。
 */
@Component
@Slf4j
public class ChatTurnOrchestrator {

    /**
     * <b>[4] 运行时分岔点</b>：这里注入的实现由 {@code agent.runtime.mode} 决定，排查「工具到底跑在
     * 哪台进程」只需看这个字段的实际类型。来源 {@link #streamReply}；去向由配置取值决定：
     * {@code embedded}（配置默认值）→ 同 JVM 的
     * {@code AgentScopeDialogueRuntime}，工具在本进程执行；{@code a2a} → {@code A2aAgentRuntime}，
     * 请求转发到 :8082，由那边的同一套运行时执行工具。正常信号：两种模式都回 {@code AgentReply}，
     * 上层代码不区分。失败分界：{@code a2a} 模式下工具动作只出现在 :8082 的日志里，本进程看不到
     * 工具调用——排查时不能据此判断「工具没执行」。
     */
    private final AgentRuntime agentRuntime;
    private final SessionStore sessionStore;
    private final AgentProperties properties;
    private final ConversationHistoryStore history;
    @NonNull
    private final Masker masker;
    private final Gatekeeper gatekeeper;
    private final ConcurrentHashMap<String, CachedTurn> completed = new ConcurrentHashMap<>();
    /** 活动轮注册表：键 userId|sessionId|taskId，单实例内存态（重启/多副本即失效）。 */
    private final ConcurrentHashMap<String, ActiveTurn> activeTurns = new ConcurrentHashMap<>();

    @Autowired
    public ChatTurnOrchestrator(AgentRuntime agentRuntime, SessionStore sessionStore,
                                AgentProperties properties, ConversationHistoryStore history,
                                Masker masker, Gatekeeper gatekeeper) {
        this.agentRuntime = agentRuntime;
        this.sessionStore = sessionStore;
        this.properties = properties;
        this.history = history;
        this.masker = masker;
        this.gatekeeper = gatekeeper;
    }

    /** 兼容既有构造点：门槛策略按配置默认分级与当前 Masker 组装。 */
    public ChatTurnOrchestrator(AgentRuntime agentRuntime, SessionStore sessionStore,
                                AgentProperties properties, ConversationHistoryStore history,
                                Masker masker) {
        this(agentRuntime, sessionStore, properties, history, masker,
                new DefaultGatekeeper(new DefaultDataClassifier(properties.guard().defaultClass()),
                        masker, properties.guard().maxPayloadBytes()));
    }

    /** 流式帧出口：由控制器提供线程安全的 SSE 发送实现。 */
    @FunctionalInterface
    public interface FrameSink {
        void send(String event, Object data);
    }

    /** 会话控制接口回执。 */
    public record InterjectionOutcome(boolean accepted, int seq, String status, String message) {
    }

    public record CancelOutcome(boolean cancelled, String reason) {
    }

    /** 一轮活动对话的控制句柄与终态认领。 */
    public static final class ActiveTurn {
        private final String userId;
        private final String sessionId;
        private final String taskId;
        private final String traceId;
        private final String key;
        private final TurnControl control;
        private final AtomicReference<String> terminalKind = new AtomicReference<>();
        private volatile FrameSink frameSink;
        private volatile String cancelReason = "USER_STOPPED";

        ActiveTurn(String userId, String sessionId, String taskId, String traceId,
                   boolean interjectionEnabled, int interjectionCapacity) {
            this.userId = userId;
            this.sessionId = sessionId;
            this.taskId = taskId;
            this.traceId = traceId;
            this.key = turnKey(userId, sessionId, taskId);
            this.control = new TurnControl(interjectionEnabled, interjectionCapacity);
        }

        public TurnControl control() {
            return control;
        }

        public String traceId() {
            return traceId;
        }

        public String taskId() {
            return taskId;
        }

        public String sessionId() {
            return sessionId;
        }

        public void setFrameSink(FrameSink frameSink) {
            this.frameSink = frameSink;
        }

        public FrameSink frameSink() {
            return frameSink;
        }

        public String cancelReason() {
            return cancelReason;
        }

        public void setCancelReason(String cancelReason) {
            if (cancelReason != null && !cancelReason.isBlank()) {
                this.cancelReason = cancelReason;
            }
        }

        /** CAS 认领唯一终态（RESULT / ERROR / CANCELLED）；抢占失败者不得再发终态帧。 */
        public boolean claimTerminal(String kind) {
            return terminalKind.compareAndSet(null, kind);
        }

        public boolean isTerminal() {
            return terminalKind.get() != null;
        }
    }

    private static String turnKey(String userId, String sessionId, String taskId) {
        return userId + "|" + sessionId + "|" + taskId;
    }

    /** 登记一轮流式对话；同键重复登记会覆盖旧活动轮（新的流式请求接管该任务号）。 */
    public ActiveTurn registerActiveTurn(String userId, String sessionId, String taskId, String traceId) {
        ActiveTurn active = new ActiveTurn(userId, sessionId, taskId, traceId,
                properties.dialogue().isInterjectionEnabled(),
                properties.dialogue().interjectionQueueCapacity());
        active.control.setListener(update -> emitInterjection(active, update));
        activeTurns.put(active.key, active);
        return active;
    }

    public void unregisterActiveTurn(ActiveTurn active) {
        if (active != null) {
            activeTurns.remove(active.key, active);
        }
    }

    /** 提交运行中插话：先按用户输入同一守门校验，再按 (userId, sessionId, taskId) 入队。 */
    public InterjectionOutcome interject(String userId, String sessionId, String taskId, String input) {
        ActiveTurn active = activeTurns.get(turnKey(userId, sessionId, taskId));
        if (active == null || active.isTerminal()) {
            return new InterjectionOutcome(false, 0, "NO_ACTIVE_TURN", "当前没有可补充的进行中对话");
        }
        if (input == null || input.isBlank()) {
            return new InterjectionOutcome(false, 0, "REJECTED", "补充内容不能为空");
        }
        GateDecision decision = gatekeeper.inspect(input);
        if (!decision.allow()) {
            return new InterjectionOutcome(false, 0, "REJECTED", "补充内容未通过安全校验：" + decision.reason());
        }
        String masked = decision.payload() == null ? input : decision.payload().content();
        InterjectionUpdate update = active.control.offer(masked);
        if (update.state() == InterjectionState.REJECTED) {
            return new InterjectionOutcome(false, update.seq(), "REJECTED",
                    update.reason() == null ? "当前无法补充" : update.reason());
        }
        return new InterjectionOutcome(true, update.seq(), "QUEUED", null);
    }

    /** 请求停止活动轮：只置取消信号，终态帧由流式执行线程统一收口。 */
    public CancelOutcome cancelActiveTurn(String userId, String sessionId, String taskId, String reason) {
        ActiveTurn active = activeTurns.get(turnKey(userId, sessionId, taskId));
        if (active == null || active.isTerminal()) {
            return new CancelOutcome(false, "NO_ACTIVE_TURN");
        }
        String effectiveReason = reason == null || reason.isBlank() ? "USER_STOPPED" : reason;
        active.setCancelReason(effectiveReason);
        boolean first = active.control.cancel();
        return new CancelOutcome(true, first ? effectiveReason : "ALREADY_CANCELLING");
    }

    private static void emitInterjection(ActiveTurn active, InterjectionUpdate update) {
        FrameSink sink = active.frameSink();
        if (sink == null) {
            return;
        }
        if (update.state() == InterjectionState.QUEUED) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("seq", update.seq());
            data.put("input", update.input());
            data.put("state", "QUEUED");
            sink.send("interjection-accepted", data);
        } else if (update.state() == InterjectionState.APPLIED) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("seq", update.seq());
            data.put("state", "APPLIED");
            data.put("checkpoint", update.checkpoint());
            sink.send("interjection-applied", data);
        }
    }
    /** 同任务号并发串行化（IDEM-01/G-11）：非 leader 请求等待 leader 完成并复用其结果，不各自执行写。 */
    private final ConcurrentHashMap<String, ReentrantLock> idemLocks = new ConcurrentHashMap<>();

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

    /** 已完成的对话轮缓存；degraded 缓存视同未命中（IDEM-02），读侧不再复用降级结果。 */
    private record CachedTurn(ChatResponse response, Instant expiresAt, boolean degraded) {
        boolean valid() {
            return !degraded && Instant.now().isBefore(expiresAt);
        }
    }

    /**
     * <b>[2] 链路位置</b>：恢复会话 → 拼装本轮请求 → 计算幂等键。来源 {@link ChatStreamController}；
     * 去向 {@link #streamReply}（流式）或 {@link #invokeSync}（同步）。正常信号：返回值里的
     * {@code idempotencyKey} 非空即表示本次可幂等复用——它要求调用方带了 {@code X-Task-Id}，
     * 且键为 {@code userId|sessionId|taskId}。失败分界：本方法只读会话、不执行工具，工具与模型的
     * 问题一律发生在下游。
     */
    public PreparedTurn prepare(ChatRequest request, boolean idempotent) {
        String traceId = TraceContext.traceIdOr("-");
        String taskId = TraceContext.taskId().orElse("-");
        String userId = TraceContext.userId().orElse("anonymous");

        ToolContext context = new ToolContext(
                userId, "nxch", List.of("operator"),
                properties.env(), request.sessionId(), taskId, traceId);

        // 会话按 (userId, sessionId) 复合键隔离：不同用户共用同一 sessionId 时互不可见槽位（SEC-01）
        SessionData session = sessionStore.load(userId, request.sessionId()).orElse(null);
        if (session == null || session.messages().isEmpty()) {
            SessionData restored = restore(request.sessionId(), userId);
            if (restored != null) {
                sessionStore.save(userId, maskSession(restored));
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

    /**
     * <b>[3] 链路位置</b>：纯转发，本层没有业务分支。来源 {@link #prepare}；去向
     * {@code AgentRuntime#invokeStream}，{@code progress} 就是 SSE「thinking」帧的出口。正常信号：
     * 运行时的阶段回调逐帧回传。失败分界：本方法不捕获异常，模型或工具的问题在下游表现为降级
     * 回复或异常，由调用方决定发 {@code result} 还是 {@code error} 帧。
     */
    public AgentReply streamReply(PreparedTurn turn, Consumer<ThinkingEvent> progress) {
        return agentRuntime.invokeStream(turn.agentRequest(), turn.context(), progress);
    }

    /**
     * 带正文增量的流式转发：{@code answer} 为空时等同旧入口；{@code progress} 走 thinking 帧、
     * {@code answer} 走 text-delta 帧，本层仍不做业务判断。
     */
    public AgentReply streamReply(PreparedTurn turn, Consumer<ThinkingEvent> progress, AnswerStream answer) {
        return agentRuntime.invokeStream(turn.agentRequest(), turn.context(), progress,
                answer == null ? AnswerStream.NONE : answer);
    }

    /** 带正文增量、取消/插话控制的流式转发。 */
    public AgentReply streamReply(PreparedTurn turn, Consumer<ThinkingEvent> progress,
                                  AnswerStream answer, TurnControl control) {
        return agentRuntime.invokeStream(turn.agentRequest(), turn.context(), progress,
                answer == null ? AnswerStream.NONE : answer, control, null);
    }

    public ChatResponse invokeSync(ChatRequest request, boolean idempotent) {
        PreparedTurn turn = prepare(request, idempotent);
        ChatResponse cached = cached(turn);
        if (cached != null) {
            return cached;
        }
        if (turn.idempotencyKey() == null) {
            return finish(turn, agentRuntime.invoke(turn.agentRequest(), turn.context()));
        }
        // 同任务号并发（G-11）：leader 执行写并写幂等缓存，非 leader 串行等待后复用结果，不产生双写。
        ReentrantLock lock = idemLocks.computeIfAbsent(turn.idempotencyKey(), k -> new ReentrantLock());
        lock.lock();
        try {
            ChatResponse hit = cached(turn);
            if (hit != null) {
                return hit;
            }
            AgentReply reply;
            try {
                reply = agentRuntime.invoke(turn.agentRequest(), turn.context());
            } catch (RuntimeException e) {
                log.warn("对话运行时异常 traceId={} taskId={}", turn.traceId(), turn.taskId(), e);
                reply = AgentReply.degraded(turn.taskId(), "本次没能完成，请稍后重试。", "模型通道异常：" + e.getMessage());
            }
            ChatResponse response = finish(turn, reply);
            if (reply.degraded()) {
                // 降级轮未写入幂等缓存：等待方不应再次执行写路径，据实提示稍后重试
                log.warn("同任务号并发等待方遇降级结果 taskId={} sessionId={}",
                        turn.taskId(), turn.request().sessionId());
                return response;
            }
            return response;
        } finally {
            lock.unlock();
        }
    }

    public ChatResponse finish(PreparedTurn turn, AgentReply reply) {
        // 超限拦截轮（IDEM-02）：被拒的超长输入若写入会话消息/历史，下一轮正常输入拼上旧历史仍会超限，
        // 导致同任务号重试永远降级；但保留 pendingTurn，让「继续」仍能重放原请求（H-06）。
        if (oversizedDenied(reply)) {
            List<SessionMessage> messages = turn.session().messages();
            List<SessionMessage> clean = messages.isEmpty()
                    ? messages
                    : messages.subList(0, messages.size() - 1);
            SessionData session = new SessionData(turn.session().sessionId(), clean,
                    turn.session().attributes(), turn.session().createdAt(), turn.session().updatedAt())
                    .withAttribute(DialogueSlots.SESSION_ATTRIBUTE, turn.exchange().slots().toJson())
                    .withAttribute(DialogueIntent.SESSION_ATTRIBUTE, turn.exchange().intent().toJson());
            if (turn.exchange().pendingTurn() != null) {
                session = session.withAttribute(PendingTurn.SESSION_ATTRIBUTE,
                        turn.exchange().pendingTurn().toJson());
            } else {
                session = session.withoutAttribute(PendingTurn.SESSION_ATTRIBUTE);
            }
            sessionStore.save(turn.userId(), maskSession(mergeRuntimeAttributes(session, turn)));
            log.warn("超限拦截轮不写入会话消息与历史 traceId={} taskId={} sessionId={}",
                    turn.traceId(), turn.taskId(), turn.request().sessionId());
        } else {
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
            // 持久化方向脱敏（J-08）：SessionStore 保存的对话消息与属性不落明文敏感信息
            sessionStore.save(turn.userId(), maskSession(mergeRuntimeAttributes(session, turn)));

            rememberTurn(turn, reply, session);
        }

        ChatResponse response = new ChatResponse(
                turn.request().sessionId(), reply.taskId(), reply.text(), reply.evidence(),
                reply.confidence(), reply.actions(), reply.usage(),
                reply.degraded(), reply.degradeReason(),
                reply.status(), reply.steps(), reply.clarification());
        // 降级轮不入幂等缓存（IDEM-02）：降级是"未完成"，缓存会让同任务号的重试永远拿到旧降级结果。
        // 标记位供读侧兜底：即使缓存中出现降级结果，也按未命中处理并重跑。
        if (turn.idempotencyKey() != null && !reply.degraded()) {
            long ttlMinutes = properties.session().ttlMinutes();
            completed.put(turn.idempotencyKey(),
                    new CachedTurn(response,
                            Instant.now().plusSeconds(Math.max(1, ttlMinutes) * 60), false));
        }
        return response;
    }

    private static boolean oversizedDenied(AgentReply reply) {
        return reply.degraded()
                && DenialReason.of(reply.degradeReason()) == DenialReason.OVERSIZED;
    }

    /** 持久化方向脱敏：与出网方向共用同一 Masker，消息与属性不落明文敏感值（J-08）。 */
    private String masked(String raw) {
        return raw == null ? "" : masker.mask(raw).content();
    }

    /**
     * 合并 agent 执行期间由 Harness 落盘的运行时属性（如 {@code harness.agent_state.agent_state}）。
     * {@code turn.session()} 是 {@code prepare} 时读取的快照，直接用它写回会抹掉 AgentState，
     * 使 Redis 会话下的跨轮恢复与压缩失效；业务属性与消息仍以本轮结果为准。
     */
    private SessionData mergeRuntimeAttributes(SessionData target, PreparedTurn turn) {
        SessionData latest = sessionStore.load(turn.userId(), turn.request().sessionId()).orElse(null);
        if (latest == null) {
            return target;
        }
        SessionData merged = target;
        for (Map.Entry<String, String> entry : latest.attributes().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("harness.") && !merged.attributes().containsKey(key)) {
                merged = merged.withAttribute(key, entry.getValue());
            }
        }
        return merged;
    }

    private SessionData maskSession(SessionData data) {
        List<SessionMessage> messages = data.messages().stream()
                .map(m -> new SessionMessage(m.role(), masked(m.content()), m.ts()))
                .toList();
        Map<String, String> attributes = new LinkedHashMap<>();
        // Harness 内部状态（AgentState/沙箱句柄）是序列化 JSON，不做文本脱敏，
        // 否则会破坏反序列化；其包含的对话内容在消息落盘时已脱敏（J-08）。
        data.attributes().forEach((k, v) -> attributes.put(k,
                k.startsWith("harness.") ? v : masked(v)));
        return new SessionData(data.sessionId(), messages, attributes, data.createdAt(), data.updatedAt());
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
