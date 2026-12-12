package com.nxch.agent.core.session;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存会话存储。仅用于本地开发与单元测试，进程重启即丢失。
 */
@Component
@ConditionalOnProperty(name = "agent.session.store", havingValue = "memory", matchIfMissing = true)
public class InMemorySessionStore implements SessionStore {

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final long ttlSeconds;

    public InMemorySessionStore(@Value("${agent.session.ttl-minutes:120}") long ttlMinutes) {
        this.ttlSeconds = ttlMinutes * 60;
    }

    @Override
    public Optional<SessionData> load(String sessionId) {
        Entry entry = store.get(sessionId);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.expireAt.isBefore(Instant.now())) {
            store.remove(sessionId);
            return Optional.empty();
        }
        return Optional.of(entry.data);
    }

    @Override
    public void save(SessionData data) {
        store.put(data.sessionId(),
                new Entry(data.keepLast(20), Instant.now().plusSeconds(ttlSeconds)));
    }

    @Override
    public void delete(String sessionId) {
        store.remove(sessionId);
    }

    @Override
    public String type() {
        return "memory";
    }

    private record Entry(SessionData data, Instant expireAt) {
    }
}
