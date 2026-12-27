package com.nxch.agent.runtime.session;

import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.IntStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class RedisSessionStoreTest {

    private static String v1(String sessionId, long ts) {
        String content = Base64.getEncoder().encodeToString("旧消息".getBytes(StandardCharsets.UTF_8));
        return "v1|1000|2000\nuser|" + content + "|" + ts + "\n";
    }

    @Test
    void readsLegacyV1SessionWithoutAttributes() {
        SessionData data = RedisSessionStore.decode("s1", v1("s1", 3000L));

        assertThat(data.messages()).extracting(SessionMessage::content).containsExactly("旧消息");
        assertThat(data.attributes()).isEmpty();
        assertThat(data.createdAt()).isEqualTo(Instant.ofEpochMilli(1000L));
        assertThat(data.updatedAt()).isEqualTo(Instant.ofEpochMilli(2000L));
    }

    @Test
    void v2RoundTripPreservesMessagesAndAttributes() {
        SessionData data = new SessionData("s2",
                List.of(SessionMessage.of("user", "新建一个需求，标题：登录失败重试"),
                        SessionMessage.of("assistant", "已识别标题")),
                Map.of("dialogueSlots", "{\"tool\":\"rdmp_requirement_create\"}"),
                Instant.ofEpochMilli(1000L), Instant.ofEpochMilli(2000L));

        SessionData restored = RedisSessionStore.decode("s2", RedisSessionStore.encode(data));

        assertThat(restored.messages()).extracting(SessionMessage::role).containsExactly("user", "assistant");
        assertThat(restored.messages()).extracting(SessionMessage::content)
                .containsExactly("新建一个需求，标题：登录失败重试", "已识别标题");
        assertThat(restored.attributes()).containsEntry("dialogueSlots", "{\"tool\":\"rdmp_requirement_create\"}");
    }

    @Test
    void oversizedSessionStillKeepsAttributesAfterTrimming() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = Mockito.mock(ValueOperations.class);
        StringRedisTemplate redis = Mockito.mock(StringRedisTemplate.class);
        Mockito.when(redis.opsForValue()).thenReturn(ops);
        RedisSessionStore store = new RedisSessionStore(redis, 120);

        List<SessionMessage> messages = IntStream.range(0, 40)
                .mapToObj(i -> SessionMessage.of("user", "x".repeat(4096)))
                .toList();
        SessionData data = new SessionData("s3", messages,
                Map.of("dialogueSlots", "{\"tool\":\"rdmp_requirement_create\"}"),
                Instant.now(), Instant.now());
        store.save(data);

        ArgumentCaptor<String> encoded = ArgumentCaptor.forClass(String.class);
        // 单键 save 委托 "anonymous" 复合键
        Mockito.verify(ops).set(eq("nxch:agent:session:anonymous:s3"), encoded.capture(), any(Duration.class));
        SessionData restored = RedisSessionStore.decode("s3", encoded.getValue());
        assertThat(restored.messages()).hasSize(10);
        assertThat(restored.attributes()).containsKey("dialogueSlots");
    }

    @Test
    void compositeKeyIsolatesSessionsAcrossUsers() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = Mockito.mock(ValueOperations.class);
        StringRedisTemplate redis = Mockito.mock(StringRedisTemplate.class);
        Mockito.when(redis.opsForValue()).thenReturn(ops);
        RedisSessionStore store = new RedisSessionStore(redis, 120);

        SessionData userA = new SessionData("s5",
                List.of(SessionMessage.of("user", "用户 A 的消息")),
                Map.of("dialogueSlots", "{}"), Instant.now(), Instant.now());
        store.save("alice", userA);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        Mockito.verify(ops).set(key.capture(), any(String.class), any(Duration.class));
        assertThat(key.getValue()).isEqualTo("nxch:agent:session:alice:s5");

        assertThat(store.load("bob", "s5")).isEmpty();
        Mockito.verify(ops).get("nxch:agent:session:bob:s5");
    }

    @Test
    void malformedAttributesDoNotBreakSessionDecode() {
        String raw = "v2|1000|2000|" + Base64.getEncoder().encodeToString("not json".getBytes(StandardCharsets.UTF_8))
                + "\nuser|" + Base64.getEncoder().encodeToString("hi".getBytes(StandardCharsets.UTF_8)) + "|3000\n";
        assertThat(RedisSessionStore.decode("s4", raw).attributes()).isEmpty();
        assertThat(RedisSessionStore.decode("s4", raw).messages()).hasSize(1);
    }
}
