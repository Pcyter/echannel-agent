package com.nxch.agent.app.controller;

import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.app.dto.ChatResponse;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

/** 任务级幂等与历史写入一致性：显式 X-Task-Id 重试不得执行第二次运行时或追加第二轮历史。 */
class ChatTurnOrchestratorTest {

    private static final AgentReply REPLY = new AgentReply("t1", "已执行查询。", List.of(),
            Confidence.MEDIUM, List.of(), Usage.unavailable(), false, null);

    /** 记录复合键调用，验证编排层确实按 (userId, sessionId) 读写会话（SEC-01）。 */
    private static final class RecordingSessionStore implements SessionStore {
        private final InMemorySessionStore delegate = new InMemorySessionStore(120);
        private final List<String> loads = new ArrayList<>();
        private final List<String> saves = new ArrayList<>();

        @Override
        public Optional<SessionData> load(String sessionId) {
            return delegate.load(sessionId);
        }

        @Override
        public Optional<SessionData> load(String userId, String sessionId) {
            loads.add(userId + "|" + sessionId);
            return delegate.load(userId, sessionId);
        }

        @Override
        public void save(SessionData data) {
            delegate.save(data);
        }

        @Override
        public void save(String userId, SessionData data) {
            saves.add(userId + "|" + data.sessionId());
            delegate.save(userId, data);
        }

        @Override
        public void delete(String sessionId) {
            delegate.delete(sessionId);
        }

        @Override
        public void delete(String userId, String sessionId) {
            delegate.delete(userId, sessionId);
        }

        @Override
        public String type() {
            return "recording";
        }
    }

    @Test
    void explicitTaskIdReuseDoesNotInvokeRuntimeOrHistoryTwice() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(REPLY);
        RecordingSessionStore sessions = new RecordingSessionStore();
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.testDefaults(), history,
                new DefaultMasker());

        TraceContext.set("trace-1", "task-1", "web-console");
        try {
            ChatRequest request = new ChatRequest("s1", "有哪些需求", List.of(), 8);
            ChatResponse first = orchestrator.invokeSync(request, true);
            ChatResponse second = orchestrator.invokeSync(request, true);

            assertThat(second).isEqualTo(first);
            Mockito.verify(runtime, Mockito.times(1)).invoke(any(AgentRequest.class), any(ToolContext.class));
            Mockito.verify(history, Mockito.times(1))
                    .appendTurn(Mockito.eq("web-console"), Mockito.eq("s1"), any(ConversationTurn.class));
            // SEC-01：会话读写按 (userId, sessionId) 复合键
            assertThat(sessions.loads).contains("web-console|s1");
            assertThat(sessions.saves).contains("web-console|s1");
            assertThat(sessions.loads).doesNotContain("s1");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void sessionStoreDoesNotPersistPlaintextSensitiveInput() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class)))
                .thenReturn(new AgentReply("t3", "已记下号码 138****8000。", List.of(),
                        Confidence.MEDIUM, List.of(), Usage.unavailable(), false, null));
        RecordingSessionStore sessions = new RecordingSessionStore();
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.testDefaults(), history,
                new DefaultMasker());

        TraceContext.set("trace-3", "task-3", "web-console");
        try {
            ChatRequest request = new ChatRequest("s6", "联系人手机号 13800138000", List.of(), 8);
            orchestrator.invokeSync(request, true);

            SessionData saved = sessions.load("web-console", "s6").orElseThrow();
            assertThat(saved.messages()).extracting(m -> m.content())
                    .allSatisfy(c -> assertThat(c).doesNotContain("13800138000").contains("138****8000"));
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void degradedReplyIsNotServedFromTaskIdempotencyCache() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class)))
                .thenReturn(AgentReply.degraded("t1", "模型通道暂时不可用。", "模拟通道故障"))
                .thenReturn(REPLY);
        SessionStore sessions = new InMemorySessionStore(120);
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.testDefaults(), history,
                new DefaultMasker());

        TraceContext.set("trace-2", "task-2", "web-console");
        try {
            ChatRequest request = new ChatRequest("s4", "创建需求：登录失败重试", List.of(), 8);
            ChatResponse first = orchestrator.invokeSync(request, true);
            assertThat(first.degraded()).isTrue();
            ChatResponse second = orchestrator.invokeSync(request, true);
            // IDEM-02：降级轮不入任务级幂等缓存，同任务号重试真正重跑并拿到正常结果
            assertThat(second.degraded()).isFalse();
            assertThat(second.text()).isEqualTo("已执行查询。");
            Mockito.verify(runtime, Mockito.times(2)).invoke(any(AgentRequest.class), any(ToolContext.class));
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void oversizedDenialDoesNotPoisonSessionHistory() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        String longInput = "评测长文本".repeat(2600);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class)))
                .thenReturn(AgentReply.degraded("t5", "输入内容超过单次上限，未能完整发出。",
                        "出网内容超限拦截：载荷超过上限: 36000 > 32768"))
                .thenReturn(REPLY);
        RecordingSessionStore sessions = new RecordingSessionStore();
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.testDefaults(), history,
                new DefaultMasker());

        TraceContext.set("trace-5", "task-5", "web-console");
        try {
            ChatResponse first = orchestrator.invokeSync(new ChatRequest("s5", longInput, List.of(), 8), true);
            assertThat(first.degraded()).isTrue();
            // 超限轮不落会话消息、不落历史，但保留 pendingTurn 供「继续」重放
            SessionData afterDenial = sessions.load("web-console", "s5").orElseThrow();
            assertThat(afterDenial.messages()).isEmpty();
            assertThat(afterDenial.attributes().values()).noneMatch(v -> v.contains("评测长文本"));
            Mockito.verify(history, Mockito.never())
                    .appendTurn(any(), any(), any(ConversationTurn.class));

            ChatResponse second = orchestrator.invokeSync(new ChatRequest("s5", "你好", List.of(), 8), true);
            assertThat(second.degraded()).isFalse();
            assertThat(sessions.load("web-console", "s5").orElseThrow().messages())
                    .extracting(m -> m.content())
                    .contains("你好")
                    .doesNotContain(longInput);
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void noExplicitTaskIdRunsEachRequestIndependently() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(REPLY);
        SessionStore sessions = Mockito.mock(SessionStore.class);
        Mockito.when(sessions.load(any(), any())).thenReturn(Optional.empty());
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.testDefaults(), history,
                new DefaultMasker());

        ChatRequest request = new ChatRequest("s2", "有哪些需求", List.of(), 8);
        assertThat(orchestrator.invokeSync(request, false)).isEqualTo(orchestrator.invokeSync(request, false));

        Mockito.verify(runtime, Mockito.times(2)).invoke(any(AgentRequest.class), any(ToolContext.class));
        Mockito.verify(history, Mockito.times(2))
                .appendTurn(any(), Mockito.eq("s2"), any(ConversationTurn.class));
    }

    @Test
    void harnessRuntimeAttributesSurviveFinishWriteBack() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        InMemorySessionStore sessions = new InMemorySessionStore(120);
        // 模拟 Harness 在 agent 执行期间把 AgentState 落进 SessionData.attributes，
        // 而编排层的 turn.session() 仍是 prepare 时读取的旧快照
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class)))
                .thenAnswer(invocation -> {
                    SessionData current = sessions.load("u1", "s-harness").orElse(SessionData.empty("s-harness"));
                    sessions.save("u1", current.withAttribute(
                            "harness.agent_state.agent_state", "{\"planModeContext\":{\"planActive\":true}}"));
                    return REPLY;
                });
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker());

        TraceContext.set("trace-h", "task-h", "u1");
        try {
            ChatResponse response = orchestrator.invokeSync(
                    new ChatRequest("s-harness", "你好", List.of(), 8), true);
            assertThat(response.degraded()).isFalse();
            SessionData saved = sessions.load("u1", "s-harness").orElseThrow();
            assertThat(saved.attributes().get("harness.agent_state.agent_state"))
                    .as("编排层写回不得抹掉 Harness 的 AgentState")
                    .contains("planActive");
            assertThat(saved.messages()).extracting(m -> m.content()).contains("已执行查询。");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void controllerHeaderEnablesIdempotency() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(REPLY);
        ChatController controller = new ChatController(
                new ChatTurnOrchestrator(runtime, new InMemorySessionStore(120),
                        AgentProperties.testDefaults(), Mockito.mock(ConversationHistoryStore.class),
                        new DefaultMasker()));

        TraceContext.set("trace-1", "task-9", "u1");
        try {
            ChatRequest request = new ChatRequest("s3", "查询需求", List.of(), 8);
            assertThat(controller.chat(request, "task-9").data())
                    .isEqualTo(controller.chat(request, "task-9").data());
            Mockito.verify(runtime, Mockito.times(1)).invoke(any(AgentRequest.class), any(ToolContext.class));
        } finally {
            TraceContext.clear();
        }
    }
}
