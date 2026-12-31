package com.nxch.agent.app.controller;

import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.InterjectionState;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.runtime.config.AgentProperties;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 活动轮登记、插话与取消的编排层行为。 */
class ChatTurnControlTest {

    private static ChatTurnOrchestrator orchestrator() {
        return new ChatTurnOrchestrator(Mockito.mock(AgentRuntime.class),
                new InMemorySessionStore(120), AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker());
    }

    @Test
    void registerInterjectAndCancelFlowIsScopedByUserAndTerminal() {
        ChatTurnOrchestrator orchestrator = orchestrator();
        ChatTurnOrchestrator.ActiveTurn active = orchestrator.registerActiveTurn(
                "u1", "s1", "task-1", "trace-1");
        List<Map<String, Object>> frames = new ArrayList<>();
        active.setFrameSink((event, data) -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) data;
            Map<String, Object> frame = new java.util.LinkedHashMap<>(payload);
            frame.put("event", event);
            frames.add(frame);
        });

        assertThat(orchestrator.interject("u2", "s1", "task-1", "补充").status())
                .isEqualTo("NO_ACTIVE_TURN");
        ChatTurnOrchestrator.InterjectionOutcome accepted = orchestrator.interject("u1", "s1", "task-1", "只看评审中的需求");
        assertThat(accepted.accepted()).isTrue();
        assertThat(accepted.seq()).isEqualTo(1);
        assertThat(frames).filteredOn(f -> "interjection-accepted".equals(f.get("event"))).hasSize(1);

        List<com.nxch.agent.core.runtime.InterjectionUpdate> drained = active.control().drainPending();
        active.control().markApplied(drained, "MODEL_CALL_BOUNDARY");
        assertThat(frames).filteredOn(f -> "interjection-applied".equals(f.get("event"))).hasSize(1);
        assertThat(drained.get(0).state()).isEqualTo(InterjectionState.QUEUED);

        ChatTurnOrchestrator.CancelOutcome cancelled = orchestrator.cancelActiveTurn(
                "u1", "s1", "task-1", "USER_STOPPED");
        assertThat(cancelled.cancelled()).isTrue();
        assertThat(active.control().isCancelled()).isTrue();
        // 重复取消在同一活动轮上仍幂等返回
        assertThat(orchestrator.cancelActiveTurn("u1", "s1", "task-1", "USER_STOPPED").cancelled()).isTrue();

        assertThat(active.claimTerminal("RESULT")).isTrue();
        assertThat(active.claimTerminal("CANCELLED")).isFalse();
        assertThat(orchestrator.cancelActiveTurn("u1", "s1", "task-1", "USER_STOPPED").reason())
                .isEqualTo("NO_ACTIVE_TURN");
        orchestrator.unregisterActiveTurn(active);
        assertThat(orchestrator.interject("u1", "s1", "task-1", "补充").status())
                .isEqualTo("NO_ACTIVE_TURN");
    }

    @Test
    void interjectionIsRejectedBySafetyGateAndQueueLimit() {
        ChatTurnOrchestrator orchestrator = orchestrator();
        ChatTurnOrchestrator.ActiveTurn active = orchestrator.registerActiveTurn(
                "u1", "s1", "task-2", "trace-2");
        ChatTurnOrchestrator.InterjectionOutcome rejected = orchestrator.interject(
                "u1", "s1", "task-2", "access_key=abcdefgh12345678");
        assertThat(rejected.accepted()).isFalse();
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.message()).contains("安全校验");
        assertThat(active.control().hasPending()).isFalse();

        for (int i = 0; i < 8; i++) {
            assertThat(orchestrator.interject("u1", "s1", "task-2", "补充" + i).accepted()).isTrue();
        }
        ChatTurnOrchestrator.InterjectionOutcome overflow = orchestrator.interject("u1", "s1", "task-2", "第九条");
        assertThat(overflow.accepted()).isFalse();
        assertThat(overflow.message()).contains("过多");
    }
}
