package com.nxch.agent.core.session;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InMemorySessionStoreTest {

    @Test
    void sameSessionIdDifferentUsersAreIsolated() {
        InMemorySessionStore store = new InMemorySessionStore(120);
        SessionData alice = new SessionData("s1",
                List.of(SessionMessage.of("user", "用户 A 的槽位")),
                Map.of("dialogueSlots", "{\"tool\":\"rdmp_requirement_create\"}"),
                Instant.now(), Instant.now());
        store.save("alice", alice);

        assertThat(store.load("alice", "s1").orElseThrow().attributes())
                .containsKey("dialogueSlots");
        // 用户 B 携带同一 sessionId 读不到 A 的槽位（SEC-01）
        assertThat(store.load("bob", "s1")).isEmpty();

        store.save("bob", new SessionData("s1",
                List.of(SessionMessage.of("user", "用户 B 的槽位")), Map.of(),
                Instant.now(), Instant.now()));
        assertThat(store.load("alice", "s1").orElseThrow().messages())
                .extracting(SessionMessage::content).containsExactly("用户 A 的槽位");
    }

    @Test
    void anonymousKeyUsedForNullOrBlankUser() {
        InMemorySessionStore store = new InMemorySessionStore(120);
        store.save("", new SessionData("s2", List.of(SessionMessage.of("user", "x")), Map.of(),
                Instant.now(), Instant.now()));

        assertThat(store.load("anonymous", "s2")).isPresent();
        // 单键读写与 "anonymous" 复合键同一份数据
        assertThat(store.load("s2")).isPresent();
    }
}
