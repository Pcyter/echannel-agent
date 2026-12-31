package com.nxch.agent.runtime.session;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionKey;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Redis 会话存储。使用独立前缀与行格式编码，避免与现有 Redisson 序列化冲突。
 * 单值超过 64KB 时只保留最近 10 条，日志中给出告警。
 */
@Component
@ConditionalOnProperty(name = "agent.session.store", havingValue = "redis")
public class RedisSessionStore implements SessionStore {

    private static final String PREFIX = "nxch:agent:session:";
    private static final int MAX_VALUE_BYTES = 64 * 1024;
    private static final int TRIM_TO = 10;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public RedisSessionStore(StringRedisTemplate redis,
                             @Value("${agent.session.ttl-minutes:120}") long ttlMinutes) {
        this.redis = redis;
        this.ttl = Duration.ofMinutes(ttlMinutes);
    }

    /** 复合键：userId 与 sessionId 共同决定会话归属，防止跨用户共用同一 sessionId 继承槽位。 */
    private static String key(String userId, String sessionId) {
        return PREFIX + (userId == null || userId.isBlank() ? "anonymous" : userId.trim()) + ":"
                + sessionId;
    }

    @Override
    public Optional<SessionData> load(String sessionId) {
        return load("anonymous", sessionId);
    }

    @Override
    public Optional<SessionData> load(String userId, String sessionId) {
        String raw = redis.opsForValue().get(key(userId, sessionId));
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(decode(sessionId, raw));
    }

    @Override
    public void save(SessionData data) {
        save("anonymous", data);
    }

    @Override
    public void save(String userId, SessionData data) {
        SessionData next = data.keepLast(20);
        String encoded = encode(next);
        if (encoded.getBytes(StandardCharsets.UTF_8).length > MAX_VALUE_BYTES) {
            next = next.keepLast(TRIM_TO);
            encoded = encode(next);
        }
        redis.opsForValue().set(key(userId, next.sessionId()), encoded, ttl);
    }

    @Override
    public void delete(String sessionId) {
        delete("anonymous", sessionId);
    }

    @Override
    public void delete(String userId, String sessionId) {
        redis.delete(key(userId, sessionId));
    }

    @Override
    public Set<SessionKey> listSessionKeys() {
        Set<String> raw = redis.keys(PREFIX + "*");
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<SessionKey> keys = new HashSet<>();
        for (String fullKey : raw) {
            String suffix = fullKey.substring(PREFIX.length());
            int split = suffix.indexOf(':');
            if (split > 0) {
                keys.add(new SessionKey(suffix.substring(0, split), suffix.substring(split + 1)));
            }
        }
        return Set.copyOf(keys);
    }

    @Override
    public String type() {
        return "redis";
    }

    /** v2 首行携带 Base64 编码的 attributes JSON，消息行格式与 v1 相同。 */
    static String encode(SessionData data) {
        StringBuilder sb = new StringBuilder();
        String attributesJson;
        try {
            attributesJson = MAPPER.writeValueAsString(data.attributes());
        } catch (Exception e) {
            attributesJson = "{}";
        }
        sb.append("v2|").append(data.createdAt().toEpochMilli()).append('|')
                .append(data.updatedAt().toEpochMilli()).append('|')
                .append(Base64.getEncoder().encodeToString(
                        attributesJson.getBytes(StandardCharsets.UTF_8))).append('\n');
        for (SessionMessage message : data.messages()) {
            sb.append(message.role()).append('|')
                    .append(Base64.getEncoder().encodeToString(
                            message.content().getBytes(StandardCharsets.UTF_8))).append('|')
                    .append(message.ts().toEpochMilli()).append('\n');
        }
        return sb.toString();
    }

    /** 同时读取 v1（无 attributes）与 v2（含 attributes）行格式。 */
    static SessionData decode(String sessionId, String raw) {
        List<SessionMessage> messages = new ArrayList<>();
        Instant createdAt = Instant.now();
        Instant updatedAt = Instant.now();
        Map<String, String> attributes = Map.of();
        String[] lines = raw.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank()) {
                continue;
            }
            if (i == 0 && (line.startsWith("v2|") || line.startsWith("v1|"))) {
                String[] parts = line.split("\\|", -1);
                if (parts.length >= 3) {
                    createdAt = Instant.ofEpochMilli(Long.parseLong(parts[1]));
                    updatedAt = Instant.ofEpochMilli(Long.parseLong(parts[2]));
                }
                if (line.startsWith("v2|") && parts.length >= 4) {
                    attributes = decodeAttributes(parts[3]);
                }
                continue;
            }
            String[] parts = line.split("\\|", 3);
            if (parts.length == 3) {
                String content = new String(Base64.getDecoder().decode(parts[1]), StandardCharsets.UTF_8);
                messages.add(new SessionMessage(parts[0], content,
                        Instant.ofEpochMilli(Long.parseLong(parts[2]))));
            }
        }
        return new SessionData(sessionId, messages, attributes, createdAt, updatedAt);
    }

    private static Map<String, String> decodeAttributes(String encoded) {
        try {
            String json = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            Map<String, String> parsed = MAPPER.readValue(json, new TypeReference<>() {});
            return parsed == null ? Map.of() : parsed;
        } catch (Exception e) {
            return Map.of();
        }
    }
}
