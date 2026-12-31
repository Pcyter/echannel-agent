package com.nxch.agent.runtime.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionKey;
import com.nxch.agent.core.session.SessionStore;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.State;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 把 AgentScope 的 {@link AgentState} 存入既有 {@link SessionStore} 的属性槽，
 * 与对话槽位共享 (userId, sessionId) 复合键、TTL 与 v1/v2 编码，不另建状态生命周期。
 *
 * <p>AgentScope 2.0.5 的 {@link AgentStateStore} 三参语义是
 * {@code (userId, sessionId, stateKey)}，框架保存/加载主 Agent 时固定传
 * {@code stateKey="agent_state"}；不要按 {@code (agentId, userId, sessionId)} 理解，
 * 否则状态会写到错误的属性键，导致跨轮无法恢复、压缩永远不触发。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SessionBackedAgentStateStore implements AgentStateStore {

    /** 框架固定的主 Agent 状态槽位键，见 ReActAgent#persistAgentStateCas。 */
    public static final String STATE_KEY = "agent_state";
    public static final String ATTRIBUTE_PREFIX = "harness.agent_state.";

    private final SessionStore sessionStore;
    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public void save(String userId, String sessionId, String stateKey, State state) {
        String user = normalize(userId);
        SessionData data = sessionStore.load(user, sessionId)
                .orElseGet(() -> SessionData.empty(sessionId));
        sessionStore.save(user, data.withAttribute(attributeKey(stateKey), serialize(state)));
    }

    @Override
    public void save(String userId, String sessionId, String stateKey, List<? extends State> states) {
        if (states == null || states.isEmpty()) {
            return;
        }
        // 框架批量保存同一槽位的一组状态；当前主 Agent 每轮只保存单个 AgentState。
        save(userId, sessionId, stateKey, states.get(states.size() - 1));
    }

    @Override
    public <T extends State> Optional<T> get(String userId, String sessionId, String stateKey, Class<T> stateClass) {
        return sessionStore.load(normalize(userId), sessionId)
                .map(session -> session.attributes().get(attributeKey(stateKey)))
                .filter(json -> json != null && !json.isBlank())
                .flatMap(json -> deserialize(json, stateClass));
    }

    @Override
    public <T extends State> List<T> getList(String userId, String sessionId, String stateKey, Class<T> stateClass) {
        return get(userId, sessionId, stateKey, stateClass).map(List::of).orElseGet(List::of);
    }

    /** 会话中是否存在主 Agent 状态；仅有对话历史不算。 */
    @Override
    public boolean exists(String userId, String sessionId) {
        return hasAttribute(new SessionKey(normalize(userId), sessionId), attributeKey(STATE_KEY));
    }

    /** 删除指定会话的主 Agent 状态，但保留对话历史与业务槽位。 */
    @Override
    public void delete(String userId, String sessionId) {
        removeAttribute(normalize(userId), sessionId, attributeKey(STATE_KEY));
    }

    /** 删除指定状态槽位（框架显式清理非默认槽位时使用）。 */
    @Override
    public void delete(String userId, String sessionId, String stateKey) {
        removeAttribute(normalize(userId), sessionId, attributeKey(stateKey));
    }

    @Override
    public Set<String> listSessionIds(String userId) {
        String user = normalize(userId);
        Set<String> sessionIds = new HashSet<>();
        for (SessionKey key : sessionStore.listSessionKeys()) {
            if (user.equals(normalize(key.userId())) && hasAttribute(key, attributeKey(STATE_KEY))) {
                sessionIds.add(key.sessionId());
            }
        }
        return Set.copyOf(sessionIds);
    }

    private boolean hasAttribute(SessionKey key, String attributeKey) {
        return sessionStore.load(normalize(key.userId()), key.sessionId())
                .map(session -> session.attributes().containsKey(attributeKey))
                .orElse(false);
    }

    private void removeAttribute(String user, String sessionId, String attributeKey) {
        sessionStore.load(user, sessionId)
                .filter(session -> session.attributes().containsKey(attributeKey))
                .ifPresent(session -> sessionStore.save(user, session.withoutAttribute(attributeKey)));
    }

    private static String attributeKey(String stateKey) {
        String key = stateKey == null || stateKey.isBlank() ? STATE_KEY : stateKey.trim();
        return ATTRIBUTE_PREFIX + key;
    }

    private static String normalize(String userId) {
        return userId == null || userId.isBlank() ? "anonymous" : userId.trim();
    }

    private String serialize(State state) {
        if (state instanceof AgentState agentState) {
            return agentState.toJson();
        }
        try {
            return mapper.writeValueAsString(state);
        } catch (Exception e) {
            log.warn("序列化 AgentState 失败 type={}", state == null ? "null" : state.getClass().getSimpleName(), e);
            return "";
        }
    }

    private <T extends State> Optional<T> deserialize(String json, Class<T> stateClass) {
        try {
            if (AgentState.class.isAssignableFrom(stateClass)) {
                return Optional.of(stateClass.cast(AgentState.fromJsonString(json)));
            }
            return Optional.ofNullable(mapper.readValue(json, stateClass));
        } catch (Exception e) {
            log.warn("恢复 AgentState 失败 type={}", stateClass.getSimpleName(), e);
            return Optional.empty();
        }
    }
}
