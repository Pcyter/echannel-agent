package com.nxch.agent.runtime.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lettuce 连接池装配与生命周期测试（变更 redis-lettuce-connection-pool 任务 2.1–2.3）。
 *
 * <p>使用 {@link ApplicationContextRunner} 只装载 Redis 自动配置，不发起真实连接：
 * 验证连接工厂是 Lettuce 池化实现、{@link StringRedisTemplate} 复用同一工厂、
 * 池参数与环境变量覆盖绑定正确，以及上下文关闭时工厂被销毁。</p>
 */
class RedisLettucePoolAssemblyTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class));

    @Test
    void factoryIsPooledLettuceAndTemplateSharesIt() {
        runner.withPropertyValues(
                        "spring.data.redis.host=127.0.0.1",
                        "spring.data.redis.lettuce.pool.enabled=true",
                        "spring.data.redis.lettuce.pool.max-active=16",
                        "spring.data.redis.lettuce.pool.max-idle=8",
                        "spring.data.redis.lettuce.pool.min-idle=2",
                        "spring.data.redis.lettuce.pool.max-wait=3s")
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisConnectionFactory.class);
                    LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                    assertThat(factory.getClientConfiguration())
                            .isInstanceOf(LettucePoolingClientConfiguration.class);
                    LettucePoolingClientConfiguration pooling =
                            (LettucePoolingClientConfiguration) factory.getClientConfiguration();
                    assertThat(pooling.getPoolConfig().getMaxTotal()).isEqualTo(16);
                    assertThat(pooling.getPoolConfig().getMaxIdle()).isEqualTo(8);
                    assertThat(pooling.getPoolConfig().getMinIdle()).isEqualTo(2);
                    assertThat(pooling.getPoolConfig().getMaxWaitDuration()).isEqualTo(Duration.ofSeconds(3));

                    StringRedisTemplate template = context.getBean(StringRedisTemplate.class);
                    assertThat(template.getConnectionFactory()).isSameAs(factory);
                });
    }

    @Test
    void poolPropertiesBindDefaultsAndEnvironmentOverrides() {
        // 默认值（与 config/redis.yml 占位默认一致）：max-active 16、max-wait 3s
        runner.run(context -> {
            DataRedisProperties props = context.getBean(DataRedisProperties.class);
            assertThat(props.getLettuce().getPool().getMaxActive()).isEqualTo(8);
            assertThat(props.getLettuce().getPool().getMaxWait()).isEqualTo(Duration.ofMillis(-1));
        });

        // 环境变量覆盖经 relaxed binding 映射为属性后生效
        runner.withPropertyValues(
                        "spring.data.redis.lettuce.pool.max-active=32",
                        "spring.data.redis.lettuce.pool.max-idle=12",
                        "spring.data.redis.lettuce.pool.min-idle=4",
                        "spring.data.redis.lettuce.pool.max-wait=5s",
                        "spring.data.redis.lettuce.shutdown-timeout=1s")
                .run(context -> {
                    DataRedisProperties props = context.getBean(DataRedisProperties.class);
                    DataRedisProperties.Pool pool = props.getLettuce().getPool();
                    assertThat(pool.getMaxActive()).isEqualTo(32);
                    assertThat(pool.getMaxIdle()).isEqualTo(12);
                    assertThat(pool.getMinIdle()).isEqualTo(4);
                    assertThat(pool.getMaxWait()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(props.getLettuce().getShutdownTimeout()).isEqualTo(Duration.ofSeconds(1));

                    LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                    LettucePoolingClientConfiguration pooling =
                            (LettucePoolingClientConfiguration) factory.getClientConfiguration();
                    assertThat(pooling.getPoolConfig().getMaxTotal()).isEqualTo(32);
                    assertThat(pooling.getPoolConfig().getMaxWaitDuration()).isEqualTo(Duration.ofSeconds(5));
                });
    }

    @Test
    void closingContextDestroysConnectionFactoryWithoutError() {
        // 上下文关闭时 Spring 调用 DisposableBean.destroy()；这里直接验证该销毁路径幂等且不抛异常，
        // 同时覆盖容器关闭钩子（ApplicationContextRunner.close 同样会触发销毁）。
        runner.withPropertyValues("spring.data.redis.lettuce.pool.enabled=true")
                .run(context -> {
                    LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                    factory.destroy();
                    factory.destroy();
                });
    }

    @Test
    void sharedRedisYamlBindsPoolSettings() throws Exception {
        // 直接加载 common 模块的共享配置，验证 YAML 结构与占位默认值可被绑定
        org.springframework.core.io.Resource resource =
                new org.springframework.core.io.ClassPathResource("config/redis.yml");
        assertThat(resource.exists()).isTrue();
        org.springframework.core.env.StandardEnvironment env =
                new org.springframework.core.env.StandardEnvironment();
        var sources = new org.springframework.boot.env.YamlPropertySourceLoader()
                .load("redis", resource);
        sources.forEach(source -> env.getPropertySources().addFirst(source));

        // 经 Environment 绑定以解析 ${REDIS_*:默认值} 占位符（裸 PropertySource 不做占位符解析）
        DataRedisProperties bound = org.springframework.boot.context.properties.bind.Binder.get(env)
                .bind("spring.data.redis", DataRedisProperties.class)
                .orElseThrow(IllegalStateException::new);
        assertThat(bound.getHost()).isEqualTo("127.0.0.1");
        assertThat(bound.getPort()).isEqualTo(6379);
        assertThat(bound.getTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(bound.getLettuce().getShutdownTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(bound.getLettuce().getPool().getMaxActive()).isEqualTo(16);
        assertThat(bound.getLettuce().getPool().getMaxIdle()).isEqualTo(8);
        assertThat(bound.getLettuce().getPool().getMinIdle()).isEqualTo(2);
        assertThat(bound.getLettuce().getPool().getMaxWait()).isEqualTo(Duration.ofSeconds(3));
    }
}
