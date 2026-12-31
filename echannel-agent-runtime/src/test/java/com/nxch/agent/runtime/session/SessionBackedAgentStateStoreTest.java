package com.nxch.agent.runtime.session;

import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 运行时状态与既有会话存储同源，且按 (userId, sessionId) 隔离。
 *
 * <p>AgentScope 2.0.5 接口语义：三参为 {@code (userId, sessionId, stateKey)}，
 * 框架固定传 {@code stateKey="agent_state"}，属性键为 {@code harness.agent_state.agent_state}。</p>
 */
class SessionBackedAgentStateStoreTest {

    private final InMemorySessionStore sessions = new InMemorySessionStore(120);
    private final SessionBackedAgentStateStore store = new SessionBackedAgentStateStore(sessions);

    @Test
    void savesRestoresEnumeratesAndDeletesStateAlongsideSessionHistory() {
        SessionData history = SessionData.empty("s1")
                .append(new SessionMessage("user", "你好", Instant.now()))
                .withAttribute("slots", "{}");
        sessions.save("u1", history);
        AgentState state = AgentState.builder().sessionId("s1").userId("u1").summary("已整理上下文").build();

        store.save("u1", "s1", "agent_state", state);

        assertThat(store.get("u1", "s1", "agent_state", AgentState.class))
                .isPresent().get().extracting(AgentState::getSummary).isEqualTo("已整理上下文");
        assertThat(store.getList("u1", "s1", "agent_state", AgentState.class)).hasSize(1);
        assertThat(store.exists("u1", "s1")).isTrue();
        assertThat(store.listSessionIds("u1")).containsExactly("s1");
        SessionData persisted = sessions.load("u1", "s1").orElseThrow();
        assertThat(persisted.attributes())
                .containsKey("slots")
                .containsKey("harness.agent_state.agent_state");
        assertThat(persisted.messages()).hasSize(1);

        store.delete("u1", "s1");
        assertThat(store.get("u1", "s1", "agent_state", AgentState.class)).isEmpty();
        assertThat(store.exists("u1", "s1")).isFalse();
        assertThat(sessions.load("u1", "s1").orElseThrow().messages()).hasSize(1);
        assertThat(sessions.load("u1", "s1").orElseThrow().attributes()).containsKey("slots");
    }

    @Test
    void sameSessionIdAcrossUsersDoesNotShareState() {
        store.save("u1", "s1", "agent_state", AgentState.builder().summary("用户A").build());

        assertThat(store.get("u2", "s1", "agent_state", AgentState.class)).isEmpty();
        assertThat(store.exists("u2", "s1")).isFalse();
        assertThat(store.listSessionIds("u1")).containsExactly("s1");
        store.delete("u1", "s1");
        assertThat(store.exists("u1", "s1")).isFalse();
        assertThat(store.listSessionIds("u1")).isEmpty();
    }

    @Test
    void missingStateReturnsEmptyWithoutError() {
        assertThat(store.get("u1", "unknown", "agent_state", AgentState.class)).isEmpty();
        assertThat(store.getList("u1", "unknown", "agent_state", AgentState.class)).isEmpty();
    }
}
