package com.nxch.agent.runtime.profile;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 用 mock 的 StringRedisTemplate 验证 Redis 画像存储的 key 映射、JSON 序列化、TTL、删除与 CAS 合并重试，
 * 不依赖真实 Redis/Docker。
 */
class RedisUserProfileMemoryStoreTest {

    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private RedisUserProfileMemoryStore store;
    private ProfileMemoryProperties properties;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        properties = new ProfileMemoryProperties();
        properties.setStore("redis");
        store = new RedisUserProfileMemoryStore(redis, properties);
    }

    @Test
    void usesIndependentPrefixAndHashedUserKey() {
        String key = store.debugKey("alice");
        assertThat(store.type()).isEqualTo("redis");
        assertThat(key).startsWith("nxch:agent:user-profile:");
        assertThat(key).doesNotContain("alice");
        assertThat(key).isEqualTo(ProfileUserKeys.redisKey("nxch:agent:user-profile:", "alice"));
        assertThat(key).doesNotContain("alice", "张三", "13800138000");
        assertThat(store.debugKey("anonymous")).isEqualTo(ProfileUserKeys.redisKey(
                "nxch:agent:user-profile:", "anonymous"));
    }

    @Test
    void saveWritesJsonWithSchemaVersionAndTtl() {
        UserProfileMemory memory = UserProfileMemory.empty("alice")
                .withFact(ProfileFact.explicit("occupation", "需求分析师"));

        store.save("alice", memory);

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        Mockito.verify(valueOps).set(eq(store.debugKey("alice")), json.capture(), eq(Duration.ofDays(365)));
        assertThat(json.getValue()).contains("\"schemaVersion\":1", "\"occupation\"", "需求分析师");
        UserProfileMemory parsed = RedisUserProfileMemoryStore.fromJson(json.getValue());
        assertThat(parsed.facts().get("occupation").value()).isEqualTo("需求分析师");
    }

    @Test
    void loadReturnsMemoryOrEmptyOnMissingAndBadJson() {
        String key = store.debugKey("alice");
        when(valueOps.get(key)).thenReturn(null);
        assertThat(store.load("alice")).isEmpty();

        when(valueOps.get(key)).thenReturn("{not-json");
        assertThat(store.load("alice")).isEmpty();

        when(valueOps.get(key)).thenReturn("{\"schemaVersion\":99,\"userId\":\"alice\",\"facts\":{}}");
        assertThat(store.load("alice")).isEmpty();

        UserProfileMemory memory = UserProfileMemory.empty("alice")
                .withFact(ProfileFact.explicit("team", "平台组"));
        when(valueOps.get(key)).thenReturn(RedisUserProfileMemoryStore.toJson(memory));
        assertThat(store.load("alice")).isPresent()
                .get().satisfies(m -> assertThat(m.facts().get("team").value()).isEqualTo("平台组"));
    }

    @Test
    void deleteRemovesKeyImmediately() {
        store.delete("alice");
        Mockito.verify(redis).delete(store.debugKey("alice"));
    }

    @Test
    void mergeUsesAtomicScriptWithPreviousValueAndRetriesOnConflict() {
        String key = store.debugKey("alice");
        AtomicReference<String> remote = new AtomicReference<>(null);
        when(valueOps.get(key)).thenAnswer(inv -> remote.get());
        // 第一次 CAS 冲突（模拟并发写），第二次成功
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(0L, 1L);

        UserProfileMemory result = store.merge("alice",
                m -> m.withFact(ProfileFact.explicit("occupation", "需求分析师")));

        assertThat(result.facts()).containsKey("occupation");
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        Mockito.verify(redis, Mockito.times(2)).execute(any(RedisScript.class),
                eq(List.of(key)), args.capture(), args.capture(), args.capture());
        assertThat(args.getAllValues().get(0)).isEqualTo("");
        assertThat(args.getAllValues().get(1).toString()).contains("\"schemaVersion\":1");
        assertThat(args.getAllValues().get(2)).isEqualTo(String.valueOf(Duration.ofDays(365).toSeconds()));
    }

    @Test
    void mergeWithExistingValuePassesOldJsonAsExpectedVersion() {
        String key = store.debugKey("alice");
        UserProfileMemory existing = UserProfileMemory.empty("alice")
                .withFact(ProfileFact.explicit("team", "平台组"));
        String existingJson = RedisUserProfileMemoryStore.toJson(existing);
        when(valueOps.get(key)).thenReturn(existingJson);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenReturn(1L);

        UserProfileMemory result = store.merge("alice",
                m -> m.withFact(ProfileFact.explicit("occupation", "需求分析师")));

        assertThat(result.facts()).containsKeys("team", "occupation");
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        Mockito.verify(redis).execute(any(RedisScript.class), eq(List.of(key)),
                args.capture(), args.capture(), args.capture());
        assertThat(args.getAllValues().get(0)).isEqualTo(existingJson);
    }

    @Test
    void mergeWithUnchangedMemorySkipsWrite() {
        String key = store.debugKey("alice");
        UserProfileMemory existing = UserProfileMemory.empty("alice")
                .withFact(ProfileFact.explicit("team", "平台组"));
        when(valueOps.get(key)).thenReturn(RedisUserProfileMemoryStore.toJson(existing));

        UserProfileMemory result = store.merge("alice", m -> m);

        assertThat(result).isEqualTo(existing);
        Mockito.verify(redis, Mockito.never()).execute(any(RedisScript.class), anyList(),
                any(), any(), any());
    }

    @Test
    void mergeTreatsCorruptJsonAsEmptyBaseAndOverwritesViaCas() {
        String key = store.debugKey("alice");
        when(valueOps.get(key)).thenReturn("{broken");
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenReturn(1L);

        UserProfileMemory result = store.merge("alice",
                m -> m.withFact(ProfileFact.explicit("occupation", "需求分析师")));

        assertThat(result.facts()).containsOnlyKeys("occupation");
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        Mockito.verify(redis).execute(any(RedisScript.class), eq(List.of(key)),
                args.capture(), args.capture(), args.capture());
        // 损坏原值作为 CAS 期望：仅在 key 未被并发改动时允许空画像基线自愈覆盖
        assertThat(args.getAllValues().get(0)).isEqualTo("{broken");
    }

    @Test
    void mergeFailsAfterExhaustingRetries() {
        String key = store.debugKey("alice");
        when(valueOps.get(key)).thenReturn(null);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenReturn(0L);

        assertThatThrownBy(() -> store.merge("alice",
                m -> m.withFact(ProfileFact.explicit("occupation", "需求分析师"))))
                .isInstanceOf(ProfileMemoryStorageException.class);
    }

    @Test
    void saveWrapsRedisFailureAsStorageException() {
        Mockito.doThrow(new IllegalStateException("redis down"))
                .when(valueOps).set(anyString(), anyString(), any(Duration.class));

        assertThatThrownBy(() -> store.save("alice", UserProfileMemory.empty("alice")))
                .isInstanceOf(ProfileMemoryStorageException.class);
    }
}
