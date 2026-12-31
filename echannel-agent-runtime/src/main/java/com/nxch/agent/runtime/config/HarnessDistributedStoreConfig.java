package com.nxch.agent.runtime.config;

import io.agentscope.harness.agent.DistributedStore;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshotSpec;
import io.agentscope.extensions.redis.RedisDistributedStore;
import io.agentscope.extensions.redis.snapshot.RedisSnapshotSpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;

/**
 * Harness 分布式底座装配（任务 5.2 / design D7）。
 *
 * <p>仅在 {@code agent.harness.distributed-enabled=true} 时生效：用与
 * {@code spring.data.redis} 相同的连接参数创建 {@link JedisPooled}，再由
 * {@link RedisDistributedStore} 一次提供分布式 {@code AgentStateStore}、沙箱快照与执行锁。</p>
 *
 * <p>键前缀使用 {@code agent.harness.state-key-prefix}（默认 {@code nxch:agent:state:}），
 * 与会话存储的 {@code nxch:agent:session:} 分离，避免两套编码互相覆盖；
 * 快照与执行锁前缀分别走 {@code snapshot-key-prefix}、{@code execution-guard-key-prefix}。</p>
 */
@Configuration
@ConditionalOnProperty(name = "agent.harness.distributed-enabled", havingValue = "true")
public class HarnessDistributedStoreConfig {

    /**
     * 销毁方法由 Spring 推断为 {@code close}；这里显式声明，确保连接池随容器关闭。
     */
    @Bean(destroyMethod = "close")
    public JedisPooled harnessJedisPooled(DataRedisProperties redisProperties) {
        String host = redisProperties.getHost() == null || redisProperties.getHost().isBlank()
                ? "127.0.0.1" : redisProperties.getHost();
        int port = redisProperties.getPort() <= 0 ? 6379 : redisProperties.getPort();
        int timeoutMs = redisProperties.getTimeout() == null
                ? 2000 : Math.toIntExact(redisProperties.getTimeout().toMillis());
        DefaultJedisClientConfig.Builder config = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(timeoutMs)
                .socketTimeoutMillis(timeoutMs)
                .database(redisProperties.getDatabase());
        String password = redisProperties.getPassword();
        if (password != null && !password.isBlank()) {
            config.password(password);
        }
        return new JedisPooled(new HostAndPort(host, port), config.build());
    }

    @Bean
    public DistributedStore harnessDistributedStore(JedisPooled harnessJedisPooled,
                                                    AgentProperties properties) {
        String prefix = properties.harness().stateKeyPrefix();
        // RedisDistributedStore 一次提供 AgentStateStore + 沙箱快照 + 执行锁；
        // 注意：框架 2.0.5 的分布式状态键不带 TTL（与会话存储 nxch:agent:session 的 TTL 不同），
        // 启用前需由运维侧补充清理策略或在后续版本扩展，避免无限增长。
        return RedisDistributedStore.fromJedis(harnessJedisPooled, prefix);
    }

    /**
     * 带 TTL 的沙箱快照规格：框架 2.0.5 的 {@link RedisDistributedStore#sandboxSnapshotSpec()}
     * 传入的 TTL 为 {@code null}（快照永不过期），因此这里显式按会话 TTL 构建快照规格并注入
     * {@link io.agentscope.harness.agent.sandbox.impl.docker.DockerFilesystemSpec#snapshotSpec}，
     * 保证会话到期后快照可自动清理。
     */
    @Bean
    public SandboxSnapshotSpec harnessSandboxSnapshotSpec(JedisPooled harnessJedisPooled,
                                                          AgentProperties properties) {
        int ttlSeconds = Math.toIntExact(java.time.Duration.ofMinutes(
                properties.session().ttlMinutes()).toSeconds());
        return new RedisSnapshotSpec(harnessJedisPooled,
                properties.harness().snapshotKeyPrefix(), ttlSeconds);
    }
}
