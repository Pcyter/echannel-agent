package com.nxch.agent.core.session;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    /** 复合键：userId 与 sessionId 共同决定会话归属，防止跨用户共用同一 sessionId。 */
    private static String key(String userId, String sessionId) {
        return (userId == null || userId.isBlank() ? "anonymous" : userId.trim()) + "\u0000" + sessionId;
    }

    @Override
    public Optional<SessionData> load(String sessionId) {
        return load("anonymous", sessionId);
    }

    @Override
    public Optional<SessionData> load(String userId, String sessionId) {
        String key = key(userId, sessionId);
        Entry entry = store.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.expireAt.isBefore(Instant.now())) {
            store.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry.data);
    }

    @Override
    public void save(SessionData data) {
        save("anonymous", data);
    }

    @Override
    public void save(String userId, SessionData data) {
        store.put(key(userId, data.sessionId()),
                new Entry(data.keepLast(20), Instant.now().plusSeconds(ttlSeconds)));
    }

    @Override
    public void delete(String sessionId) {
        delete("anonymous", sessionId);
    }

    @Override
    public void delete(String userId, String sessionId) {
        store.remove(key(userId, sessionId));
    }

    @Override
    public Set<SessionKey> listSessionKeys() {
        Set<SessionKey> keys = new HashSet<>();
        for (Map.Entry<String, Entry> item : store.entrySet()) {
            if (item.getValue().expireAt.isBefore(Instant.now())) {
                store.remove(item.getKey());
                continue;
            }
            int split = item.getKey().indexOf('\u0000');
            if (split > 0) {
                keys.add(new SessionKey(item.getKey().substring(0, split), item.getKey().substring(split + 1)));
            }
        }
        return Set.copyOf(keys);
    }

    @Override
    public String type() {
        return "memory";
    }

    private record Entry(SessionData data, Instant expireAt) {
    }
}
