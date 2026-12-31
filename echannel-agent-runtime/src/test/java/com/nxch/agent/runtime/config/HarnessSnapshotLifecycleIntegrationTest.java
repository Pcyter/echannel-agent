package com.nxch.agent.runtime.config;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.extensions.redis.RedisDistributedStore;
import io.agentscope.extensions.redis.snapshot.RedisSnapshotSpec;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.agentscope.harness.agent.sandbox.SandboxIsolationKey;
import io.agentscope.harness.agent.sandbox.SandboxLease;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshot;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 5.3 真实 Redis 验收：快照 TTL、跨副本恢复、清理后不可恢复与执行锁幂等释放。
 *
 * <p>默认不运行；设置 {@code AGENT_TEST_REDIS=1} 才执行。</p>
 */
@EnabledIfEnvironmentVariable(named = "AGENT_TEST_REDIS", matches = "1")
class HarnessSnapshotLifecycleIntegrationTest {

    private static final int SNAPSHOT_TTL_SECONDS = 120;
    private static JedisPooled jedis;
    private static String prefix;

    @BeforeAll
    static void connect() {
        String host = System.getenv().getOrDefault("REDIS_HOST", "127.0.0.1");
        int port = Integer.parseInt(System.getenv().getOrDefault("REDIS_PORT", "6379"));
        String password = System.getenv().getOrDefault("REDIS_PASSWORD", "Newland#$10086");
        DefaultJedisClientConfig.Builder cfg = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(2000).socketTimeoutMillis(2000);
        if (password != null && !password.isBlank()) {
            cfg.password(password);
        }
        jedis = new JedisPooled(new HostAndPort(host, port), cfg.build());
        jedis.ping();
        prefix = "nxch:test:snapshot:" + UUID.randomUUID().toString().replace("-", "") + ":";
    }

    @AfterAll
    static void cleanup() {
        if (jedis == null) {
            return;
        }
        try {
            Set<String> keys = jedis.keys(prefix + "*");
            if (keys != null && !keys.isEmpty()) {
                jedis.del(keys.toArray(String[]::new));
            }
        } finally {
            jedis.close();
        }
    }

    @Test
    void snapshotHasTtlRecoversAcrossReplicasAndDisappearsAfterCleanup() throws Exception {
        RedisSnapshotSpec replicaA = new RedisSnapshotSpec(jedis, prefix, SNAPSHOT_TTL_SECONDS);
        RedisSnapshotSpec replicaB = new RedisSnapshotSpec(jedis, prefix, SNAPSHOT_TTL_SECONDS);
        String snapshotId = "snap-" + UUID.randomUUID();
        byte[] payload = ("workspace-archive-" + snapshotId).getBytes(StandardCharsets.UTF_8);

        SandboxSnapshot written = replicaA.build(snapshotId);
        written.persist(new ByteArrayInputStream(payload));

        Set<String> keys = jedis.keys(prefix + "*" + snapshotId + "*");
        assertThat(keys).as("快照必须落到带前缀的 Redis 键").hasSize(1);
        String key = keys.iterator().next();
        long ttl = jedis.ttl(key);
        assertThat(ttl).as("快照键必须带 TTL，避免无限增长").isBetween(1L, (long) SNAPSHOT_TTL_SECONDS);

        SandboxSnapshot recovered = replicaB.build(snapshotId);
        assertThat(recovered.isRestorable()).isTrue();
        assertThat(recovered.restore().readAllBytes()).isEqualTo(payload);

        // 模拟会话 TTL 到期或运维按会话清理
        jedis.del(key);
        assertThat(recovered.isRestorable()).as("清理后不得再恢复过期快照").isFalse();
    }

    @Test
    void executionGuardLeaseIsReleasedForIdempotentResume() throws Exception {
        RedisDistributedStore storeA = RedisDistributedStore.fromJedis(jedis, prefix);
        RedisDistributedStore storeB = RedisDistributedStore.fromJedis(jedis, prefix);
        SandboxExecutionGuard guardA = storeA.sandboxExecutionGuard();
        SandboxExecutionGuard guardB = storeB.sandboxExecutionGuard();
        RuntimeContext context = RuntimeContext.builder().userId("u-resume").sessionId("s-resume").build();
        SandboxIsolationKey key = SandboxIsolationKey.resolve(IsolationScope.SESSION, context, "echannel-dialogue")
                .orElseThrow();

        try (SandboxLease first = guardA.tryEnter(key)) {
            assertThat(first).isNotNull();
            assertThat(jedis.keys(prefix + "*")).as("执行锁必须落 Redis").isNotEmpty();
        }
        try (SandboxLease second = guardB.tryEnter(key)) {
            assertThat(second).as("轮末释放后，跨副本续跑可再次获得执行锁").isNotNull();
        }
    }
}
