package com.nxch.agent.runtime.profile;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 用户级长期画像聚合。userId 不进入 JSON 主体以外的存储 key 语义；
 * 存储层按规范化用户标识独立建 key。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UserProfileMemory(int schemaVersion, String userId, Map<String, ProfileFact> facts,
                                Instant createdAt, Instant updatedAt) {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    public UserProfileMemory {
        facts = facts == null ? new LinkedHashMap<>() : new LinkedHashMap<>(facts);
        createdAt = createdAt == null ? Instant.now() : createdAt;
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
    }

    public static UserProfileMemory empty(String userId) {
        Instant now = Instant.now();
        return new UserProfileMemory(CURRENT_SCHEMA_VERSION, userId, new LinkedHashMap<>(), now, now);
    }

    public UserProfileMemory withFact(ProfileFact fact) {
        Map<String, ProfileFact> next = new LinkedHashMap<>(facts);
        next.put(fact.field(), fact);
        return new UserProfileMemory(schemaVersion, userId, next, createdAt, Instant.now());
    }

    public UserProfileMemory withoutField(String field) {
        Map<String, ProfileFact> next = new LinkedHashMap<>(facts);
        next.remove(field);
        return new UserProfileMemory(schemaVersion, userId, next, createdAt, Instant.now());
    }

    public UserProfileMemory cleared() {
        return new UserProfileMemory(schemaVersion, userId, new LinkedHashMap<>(), createdAt, Instant.now());
    }
}
