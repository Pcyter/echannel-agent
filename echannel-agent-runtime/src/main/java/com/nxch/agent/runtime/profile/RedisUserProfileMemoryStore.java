package com.nxch.agent.runtime.profile;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Redis 用户画像存储：独立前缀 + 带 schemaVersion 的 JSON value；写入设置并续期 TTL，删除立即 del。
 *
 * <p>并发更新通过 Lua 原子脚本完成 read-merge-write：合并函数先在 JVM 内基于最新快照计算，
 * 再由脚本校验旧 JSON 未被其他实例改变；冲突时重读重试。Redis 异常由服务层降级，本类不吞异常。</p>
 */
@Component
@Slf4j
@ConditionalOnProperty(prefix = "agent.profile-memory", name = "enabled", havingValue = "true",
        matchIfMissing = true)
@ConditionalOnProperty(prefix = "agent.profile-memory", name = "store", havingValue = "redis")
public class RedisUserProfileMemoryStore implements UserProfileMemoryStore {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final int MAX_MERGE_ATTEMPTS = 5;

    /**
     * KEYS[1]=画像 key；ARGV[1]=期望旧值（空串表示 key 不存在），ARGV[2]=新 JSON，ARGV[3]=TTL 秒。
     * 返回：1 写入成功；0 版本冲突需重试。
     */
    private static final DefaultRedisScript<Long> CAS_SCRIPT = new DefaultRedisScript<>("""
            local current = redis.call('GET', KEYS[1])
            local expected = ARGV[1]
            if expected == '' then
                if current ~= false then
                    return 0
                end
            else
                if current ~= expected then
                    return 0
                end
            end
            redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ProfileMemoryProperties properties;
    private final Duration ttl;

    public RedisUserProfileMemoryStore(StringRedisTemplate redis, ProfileMemoryProperties properties) {
        this.redis = redis;
        this.properties = properties;
        this.ttl = Duration.ofDays(Math.max(1, properties.getTtlDays()));
    }

    @Override
    public Optional<UserProfileMemory> load(String userId) {
        String key = key(userId);
        String raw = redis.opsForValue().get(key);
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            UserProfileMemory memory = MAPPER.readValue(raw, UserProfileMemory.class);
            if (memory.schemaVersion() != UserProfileMemory.CURRENT_SCHEMA_VERSION) {
                log.warn("用户画像 schemaVersion 不兼容，按空画像处理 keySuffix={} schemaVersion={}",
                        ProfileUserKeys.redisSuffix(userId), memory.schemaVersion());
                return Optional.empty();
            }
            return Optional.of(memory);
        } catch (Exception e) {
            // 坏 JSON 不阻断对话：保留原 key 供排查，调用方按空画像继续。
            log.warn("用户画像 JSON 读取失败，按空画像处理 keySuffix={} reason={}",
                    ProfileUserKeys.redisSuffix(userId), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @Override
    public void save(String userId, UserProfileMemory memory) {
        String key = key(userId);
        try {
            redis.opsForValue().set(key, MAPPER.writeValueAsString(memory), ttl);
        } catch (Exception e) {
            throw new ProfileMemoryStorageException("画像序列化或写入失败", e);
        }
    }

    @Override
    public void delete(String userId) {
        redis.delete(key(userId));
    }

    @Override
    public UserProfileMemory merge(String userId, UnaryOperator<UserProfileMemory> operation) {
        String key = key(userId);
        for (int attempt = 1; attempt <= MAX_MERGE_ATTEMPTS; attempt++) {
            String raw = redis.opsForValue().get(key);
            UserProfileMemory current;
            if (raw == null || raw.isBlank()) {
                current = UserProfileMemory.empty(ProfileUserKeys.normalize(userId));
            } else {
                try {
                    current = MAPPER.readValue(raw, UserProfileMemory.class);
                } catch (Exception e) {
                    // 保留损坏原值作为 CAS 期望：只有 key 未被其他实例改动时，才用空画像合并结果自愈覆盖。
                    log.warn("用户画像合并前 JSON 损坏，将基于原 key 做 CAS 修复 keySuffix={}",
                            ProfileUserKeys.redisSuffix(userId));
                    current = UserProfileMemory.empty(ProfileUserKeys.normalize(userId));
                }
            }
            UserProfileMemory next = operation.apply(current);
            if (next == current) {
                return current;
            }
            String nextJson;
            try {
                nextJson = MAPPER.writeValueAsString(next);
            } catch (Exception e) {
                throw new ProfileMemoryStorageException("画像序列化失败", e);
            }
            Long result = redis.execute(CAS_SCRIPT, List.of(key),
                    raw == null ? "" : raw, nextJson, String.valueOf(ttl.toSeconds()));
            if (result != null && result == 1L) {
                return next;
            }
        }
        throw new ProfileMemoryStorageException("用户画像并发更新冲突，重试次数已耗尽", null);
    }

    @Override
    public String type() {
        return "redis";
    }

    private String key(String userId) {
        return ProfileUserKeys.redisKey(properties.getKeyPrefix(), userId);
    }

    /** 仅供测试断言独立前缀与摘要映射。 */
    String debugKey(String userId) {
        return key(userId);
    }

    static String toJson(UserProfileMemory memory) {
        try {
            return MAPPER.writeValueAsString(memory);
        } catch (Exception e) {
            throw new ProfileMemoryStorageException("画像序列化失败", e);
        }
    }

    static UserProfileMemory fromJson(String raw) {
        try {
            return MAPPER.readValue(raw, UserProfileMemory.class);
        } catch (Exception e) {
            throw new ProfileMemoryStorageException("画像反序列化失败", e);
        }
    }

    static Instant now() {
        return Instant.now();
    }
}
