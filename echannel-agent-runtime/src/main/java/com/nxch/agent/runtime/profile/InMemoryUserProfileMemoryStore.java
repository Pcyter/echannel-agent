package com.nxch.agent.runtime.profile;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 进程内画像存储：仅用于本地与测试，重启丢失；支持独立 TTL 与 per-user 写锁。
 */
@Component
@ConditionalOnProperty(prefix = "agent.profile-memory", name = "enabled", havingValue = "true",
        matchIfMissing = true)
@ConditionalOnProperty(prefix = "agent.profile-memory", name = "store", havingValue = "memory",
        matchIfMissing = true)
public class InMemoryUserProfileMemoryStore implements UserProfileMemoryStore {

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Duration ttl;

    public InMemoryUserProfileMemoryStore(ProfileMemoryProperties properties) {
        this.ttl = Duration.ofDays(Math.max(1, properties.getTtlDays()));
    }

    /** 测试与无 Spring 装配场景：默认 365 天。 */
    public InMemoryUserProfileMemoryStore() {
        this.ttl = Duration.ofDays(365);
    }

    @Override
    public Optional<UserProfileMemory> load(String userId) {
        String key = ProfileUserKeys.normalize(userId);
        Entry entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.expiresAt().isBefore(Instant.now())) {
            entries.remove(key, entry);
            return Optional.empty();
        }
        return Optional.of(entry.memory());
    }

    @Override
    public void save(String userId, UserProfileMemory memory) {
        String key = ProfileUserKeys.normalize(userId);
        ReentrantLock lock = locks.computeIfAbsent(key, ignored -> new ReentrantLock());
        lock.lock();
        try {
            entries.put(key, new Entry(memory, Instant.now().plus(ttl)));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void delete(String userId) {
        String key = ProfileUserKeys.normalize(userId);
        ReentrantLock lock = locks.computeIfAbsent(key, ignored -> new ReentrantLock());
        lock.lock();
        try {
            entries.remove(key);
        } finally {
            lock.unlock();
        }
    }

    /** per-user 合并写入口：读—改—写在同一把用户锁内完成。 */
    @Override
    public UserProfileMemory merge(String userId, java.util.function.UnaryOperator<UserProfileMemory> operation) {
        String key = ProfileUserKeys.normalize(userId);
        ReentrantLock lock = locks.computeIfAbsent(key, ignored -> new ReentrantLock());
        lock.lock();
        try {
            UserProfileMemory current = load(key).orElseGet(() -> UserProfileMemory.empty(key));
            UserProfileMemory next = operation.apply(current);
            if (next != current) {
                save(key, next);
            }
            return next;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public String type() {
        return "memory";
    }

    private record Entry(UserProfileMemory memory, Instant expiresAt) {
    }
}
