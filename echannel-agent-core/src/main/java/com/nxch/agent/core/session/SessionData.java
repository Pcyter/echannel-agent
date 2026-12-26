package com.nxch.agent.core.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会话数据。只保存对话摘要与元数据，不保存模型原始出入参。
 */
public record SessionData(
        String sessionId,
        List<SessionMessage> messages,
        Map<String, String> attributes,
        Instant createdAt,
        Instant updatedAt
) {

    public SessionData {
        messages = messages == null ? List.of() : List.copyOf(messages);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    public static SessionData empty(String sessionId) {
        Instant now = Instant.now();
        return new SessionData(sessionId, List.of(), Map.of(), now, now);
    }

    public SessionData append(SessionMessage message) {
        List<SessionMessage> next = new ArrayList<>(messages);
        next.add(message);
        return new SessionData(sessionId, next, attributes, createdAt, Instant.now());
    }

    public SessionData withAttribute(String key, String value) {
        Map<String, String> next = new LinkedHashMap<>(attributes);
        next.put(key, value);
        return new SessionData(sessionId, messages, next, createdAt, Instant.now());
    }

    /** 删除一个会话属性（用于清除已完成的 pendingTurn）。 */
    public SessionData withoutAttribute(String key) {
        if (!attributes.containsKey(key)) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(attributes);
        next.remove(key);
        return new SessionData(sessionId, messages, next, createdAt, Instant.now());
    }

    /** 只保留最近 N 条，用于控制单会话体积 */
    public SessionData keepLast(int n) {
        if (messages.size() <= n) {
            return this;
        }
        List<SessionMessage> next = messages.subList(messages.size() - n, messages.size());
        return new SessionData(sessionId, next, attributes, createdAt, Instant.now());
    }
}
