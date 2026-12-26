package com.nxch.agent.app.controller;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

/** 任务级幂等与历史写入一致性：显式 X-Task-Id 重试不得执行第二次运行时或追加第二轮历史。 */
class ChatTurnOrchestratorTest {

    private static final AgentReply REPLY = new AgentReply("t1", "已执行查询。", List.of(),
            Confidence.MEDIUM, List.of(), Usage.unavailable(), false, null);

    @Test
    void explicitTaskIdReuseDoesNotInvokeRuntimeOrHistoryTwice() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(REPLY);
        SessionStore sessions = new InMemorySessionStore(120);
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.defaults(), history);

        TraceContext.set("trace-1", "task-1", "web-console");
        try {
            ChatRequest request = new ChatRequest("s1", "有哪些需求", List.of(), 8);
            ChatResponse first = orchestrator.invokeSync(request, true);
            ChatResponse second = orchestrator.invokeSync(request, true);

            assertThat(second).isEqualTo(first);
            Mockito.verify(runtime, Mockito.times(1)).invoke(any(AgentRequest.class), any(ToolContext.class));
            Mockito.verify(history, Mockito.times(1))
                    .appendTurn(Mockito.eq("web-console"), Mockito.eq("s1"), any(ConversationTurn.class));
            assertThat(sessions.load("s1").orElseThrow().messages())
                    .extracting(m -> m.role()).containsExactly("user", "assistant");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void noExplicitTaskIdRunsEachRequestIndependently() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(REPLY);
        SessionStore sessions = Mockito.mock(SessionStore.class);
        Mockito.when(sessions.load(any())).thenReturn(Optional.empty());
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessions, AgentProperties.defaults(), history);

        ChatRequest request = new ChatRequest("s2", "有哪些需求", List.of(), 8);
        assertThat(orchestrator.invokeSync(request, false)).isEqualTo(orchestrator.invokeSync(request, false));

        Mockito.verify(runtime, Mockito.times(2)).invoke(any(AgentRequest.class), any(ToolContext.class));
        Mockito.verify(history, Mockito.times(2))
                .appendTurn(any(), Mockito.eq("s2"), any(ConversationTurn.class));
    }

    @Test
    void controllerHeaderEnablesIdempotency() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(REPLY);
        ChatController controller = new ChatController(
                new ChatTurnOrchestrator(runtime, new InMemorySessionStore(120),
                        AgentProperties.defaults(), Mockito.mock(ConversationHistoryStore.class)));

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
