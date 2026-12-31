package com.nxch.agent.runtime.config;

import com.nxch.agent.runtime.session.SessionBackedAgentStateStore;
import io.agentscope.core.state.AgentState;
import io.agentscope.extensions.redis.RedisDistributedStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 5.2 真实 Redis 验收（可选）：跨“副本”恢复与跨用户同 sessionId 隔离。
 *
 * <p>默认不运行，避免 CI 无 Redis 时失败；显式设置 {@code AGENT_TEST_REDIS=1} 才执行。
 * 连接参数复用 {@code REDIS_HOST/PORT/PASSWORD}，使用独立随机前缀并在结束后 scan 删除。</p>
 */
@EnabledIfEnvironmentVariable(named = "AGENT_TEST_REDIS", matches = "1")
class RedisDistributedStoreIntegrationTest {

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
        prefix = "nxch:test:harness:" + UUID.randomUUID().toString().replace("-", "") + ":";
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
    void sameUserAndSessionRecoversAcrossReplicasButDifferentUserDoesNot() {
        // 两个独立 RedisDistributedStore 实例模拟两个副本
        RedisDistributedStore replicaA = RedisDistributedStore.fromJedis(jedis, prefix);
        RedisDistributedStore replicaB = RedisDistributedStore.fromJedis(jedis, prefix);

        AgentState stateA = AgentState.builder().build();
        stateA.getPlanModeContext().setPlanActive(true);
        stateA.getPlanModeContext().setCurrentPlanFile("plans/PLAN.md");

        replicaA.agentStateStore().save("u1", "s1", SessionBackedAgentStateStore.STATE_KEY, stateA);

        var recovered = replicaB.agentStateStore().get(
                "u1", "s1", SessionBackedAgentStateStore.STATE_KEY, AgentState.class);
        assertThat(recovered).isPresent();
        assertThat(recovered.get().getPlanModeContext().isPlanActive()).isTrue();
        assertThat(recovered.get().getPlanModeContext().getCurrentPlanFile())
                .isEqualTo("plans/PLAN.md");
        assertThat(replicaB.agentStateStore().exists("u1", "s1")).isTrue();

        // 不同用户、同一 sessionId：不得共享状态
        assertThat(replicaB.agentStateStore().get(
                "u2", "s1", SessionBackedAgentStateStore.STATE_KEY, AgentState.class)).isEmpty();
        assertThat(replicaB.agentStateStore().exists("u2", "s1")).isFalse();
        assertThat(replicaB.agentStateStore().listSessionIds("u1")).contains("s1");
        assertThat(replicaB.agentStateStore().listSessionIds("u2")).doesNotContain("s1");
    }
}
