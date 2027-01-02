package com.nxch.agent.runtime.profile;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryUserProfileMemoryStoreTest {

    private final InMemoryUserProfileMemoryStore store = new InMemoryUserProfileMemoryStore();

    @Test
    void crudRoundTripAndType() {
        assertThat(store.type()).isEqualTo("memory");
        assertThat(store.load("alice")).isEmpty();

        UserProfileMemory saved = store.merge("alice",
                memory -> memory.withFact(ProfileFact.explicit("occupation", "需求分析师")));
        assertThat(saved.facts()).containsKey("occupation");
        assertThat(store.load("alice")).isPresent()
                .get().satisfies(m -> assertThat(m.facts().get("occupation").value()).isEqualTo("需求分析师"));

        store.delete("alice");
        assertThat(store.load("alice")).isEmpty();
    }

    @Test
    void usersAreIsolatedAndNormalized() {
        store.merge("alice", m -> m.withFact(ProfileFact.explicit("occupation", "需求分析师")));
        store.merge(" bob ", m -> m.withFact(ProfileFact.explicit("team", "平台组")));

        assertThat(store.load("alice").orElseThrow().facts()).containsOnlyKeys("occupation");
        assertThat(store.load("bob").orElseThrow().facts()).containsOnlyKeys("team");
        assertThat(store.load("anonymous")).isEmpty();
    }

    @Test
    void unchangedMergeDoesNotRenewEntry() {
        store.merge("alice", m -> m.withFact(ProfileFact.explicit("occupation", "需求分析师")));
        UserProfileMemory before = store.load("alice").orElseThrow();
        UserProfileMemory same = store.merge("alice", m -> m);
        assertThat(same).isSameAs(before);
    }

    @Test
    void concurrentMergesOnSameUserDoNotLoseUpdates() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    store.merge("alice", memory -> memory.withFact(
                            ProfileFact.explicit("f" + index, "v" + index)));
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(store.load("alice").orElseThrow().facts()).hasSize(threads);
    }

    @Test
    void expiredEntryIsDroppedOnLoad() throws Exception {
        ProfileMemoryProperties properties = new ProfileMemoryProperties();
        properties.setTtlDays(1);
        InMemoryUserProfileMemoryStore ttlStore = new InMemoryUserProfileMemoryStore(properties);
        ttlStore.save("alice", UserProfileMemory.empty("alice")
                .withFact(ProfileFact.explicit("team", "平台组")));
        assertThat(ttlStore.load("alice")).isPresent();

        // 反射把条目过期时间拨到过去，模拟 TTL 到期，不等待真实时间
        var entriesField = InMemoryUserProfileMemoryStore.class.getDeclaredField("entries");
        entriesField.setAccessible(true);
        @SuppressWarnings("unchecked")
        var entries = (java.util.concurrent.ConcurrentHashMap<String, Object>) entriesField.get(ttlStore);
        Object entry = entries.get("alice");
        var expiresAtField = entry.getClass().getDeclaredField("expiresAt");
        expiresAtField.setAccessible(true);
        var memoryField = entry.getClass().getDeclaredField("memory");
        memoryField.setAccessible(true);
        entries.put("alice", newEntry(entry.getClass(), (UserProfileMemory) memoryField.get(entry),
                java.time.Instant.now().minusSeconds(5)));

        assertThat(ttlStore.load("alice")).isEmpty();
    }

    private static Object newEntry(Class<?> type, UserProfileMemory memory, java.time.Instant expiresAt)
            throws Exception {
        var constructor = type.getDeclaredConstructor(UserProfileMemory.class, java.time.Instant.class);
        constructor.setAccessible(true);
        return constructor.newInstance(memory, expiresAt);
    }
}
